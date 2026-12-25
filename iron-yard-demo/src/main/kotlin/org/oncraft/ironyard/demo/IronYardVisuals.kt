package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderIronYardMesh
import org.oncraft.render.api.RenderIronYardObject
import org.oncraft.render.api.RenderVector3
import java.util.LinkedHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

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
                // Client local_from_vectors builds Ry(rotation.y) * Rx(rotation.x) * Rz(rotation.z)
                // (glam EulerRot::YXZ static frame). Therefore rotation must be
                // (pitch, headingYaw, roll) directly: heading yaw `c.A` is never folded
                // through asin into [-90, 90] and pitch never divides by cos(c.A) near zero
                // (the old atan2(sp, cos(c.A)*cp) formula stood cars on end near heading +-90 deg).
                rotation = RenderVector3(
                    c.pitch / IronYardMath.DEG,
                    c.A,
                    c.roll / IronYardMath.DEG,
                ),
                scale = RenderVector3(1.0, 1.0, 1.0),
                visible = true,
                color = c.paintColor("hood") ?: IronYardData.native[c.i],
                // Car root is a kind=0 group (no mesh of its own), so native uses
                // its `emissive` as the stop-light intensity channel for attached
                // red lamp lenses/diodes and tail strips (0.25 running glow in
                // races, 1.0 brake, 0.0 outside active play). Never tints panels.
                emissive = if (sim.state == IronYardSimulation.State.PLAYING) {
                    if (c.braking) 1.0 else 0.25
                } else {
                    0.0
                },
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
            // Painted body panels and tinted glass keep their authored part
            // anchors (unoverride children inherit the car root pose). The
            // native renderer applies `alpha`/`blend` to glass geometries.
            for (p in c.parts.values) {
                if (p.free || p.off || p.objectIndex < 0) continue
                val key = p.key
                val glass = Regex("^(wind|rear|port)").containsMatchIn(key)
                val panel = Regex("^(hood|roof|deck|quarter|door|fender)").containsMatchIn(key)
                if (!glass && !panel) continue
                out += RenderIronYardObject(
                    index = p.objectIndex,
                    position = RenderVector3(p.px, p.py, p.pz),
                    rotation = RenderVector3(
                        p.rx / IronYardMath.DEG,
                        p.ry / IronYardMath.DEG,
                        p.rz / IronYardMath.DEG,
                    ),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForPart(c, key),
                    emissive = IronYardPalette.emissiveForPart(c, key),
                    alpha = if (glass) c.paintAlpha(key) / 100.0 else 1.0,
                    blend = glass,
                )
            }
            // Non-hinged parts shifted by impacts (`p.shift`) still move in pose.
            for (p in c.parts.values) {
                val s = p.shift ?: continue
                if (p.hinge != null || p.free || p.off || p.objectIndex < 0) continue
                out += RenderIronYardObject(
                    index = p.objectIndex,
                    position = RenderVector3(p.px + s.x, p.py + s.y, p.pz + s.z),
                    rotation = RenderVector3(
                        p.rx / IronYardMath.DEG,
                        p.ry / IronYardMath.DEG,
                        (p.rz + s.twist) / IronYardMath.DEG,
                    ),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForPart(c, p.key),
                    emissive = IronYardPalette.emissiveForPart(c, p.key),
                    alpha = 1.0,
                    blend = false,
                )
            }
            // Hinged parts and hitch children: doors, hood/deck with boost/spoiler,
            // bumpers/rams/lamps — all poses come from the shared helper so stock
            // overrides and built dynamic meshes never diverge.
            for (p in c.parts.values) {
                if (p.hinge == null || p.free || p.off) continue
                val pose = computePartLocalPose(sim, c, p)
                out += RenderIronYardObject(
                    index = p.objectIndex,
                    position = pose.pos,
                    rotation = pose.rot,
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForPart(c, p.key),
                    emissive = IronYardPalette.emissiveForPart(c, p.key),
                    alpha = 1.0,
                    blend = false,
                )
            }
            for (key in listOf("boost", "mod_boost", "spoiler", "mod_spoiler")) {
                val m = c.parts[key] ?: continue
                val pose = hitchPose(sim, c, m) ?: continue
                out += RenderIronYardObject(
                    index = m.objectIndex,
                    position = pose.pos,
                    rotation = pose.rot,
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    visible = true,
                    color = IronYardPalette.colorForPart(c, m.key),
                    emissive = IronYardPalette.emissiveForPart(c, m.key),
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
            val glass = Regex("^(wind|rear|port)").containsMatchIn(f.piece.key)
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
                alpha = if (glass) c.paintAlpha(f.piece.key) / 100.0 else 1.0,
                blend = glass,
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

/** Car-root-local pose (scene units, radians YXZ like `RenderEntity`). */
data class LocalPose(val pos: RenderVector3, val rot: RenderVector3) {
    val x: Double get() = pos.x
    val y: Double get() = pos.y
    val z: Double get() = pos.z
}

/**
 * Car-root-local pose of a hinged part (`p.hinge != null`). Also updates
 * `p.lastPose` like the original render loop so `eject` spawns debris from the
 * current swing position.
 */
fun IronYardVisuals.computePartLocalPose(
    sim: IronYardSimulation,
    c: IronYardCar,
    p: CarPart,
): LocalPose {
    val t = p.hinge ?: return LocalPose(
        RenderVector3(p.px, p.py, p.pz),
        RenderVector3(p.rx / IronYardMath.DEG, p.ry / IronYardMath.DEG, p.rz / IronYardMath.DEG),
    )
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
    return LocalPose(RenderVector3(x, y, z), RenderVector3(rx, ry, rz))
}

/**
 * Car-root-local pose of a `boost`/`spoiler` (or `mod_` variant) riding on its
 * parent hood/deck hinge. Returns null when the child should not be hitch-driven
 * (parent has no hinge, missing, or spoiler sits too high on the trunk).
 */
fun IronYardVisuals.hitchPose(
    sim: IronYardSimulation,
    c: IronYardCar,
    m: CarPart,
): LocalPose? {
    if (m.free || m.off) return null
    val front = m.key == "boost" || m.key == "mod_boost"
    val key = if (front) "boost" else if (m.key == "spoiler" || m.key == "mod_spoiler") "spoiler" else return null
    if (!front && m.py > c.dims[0] + 18) return null
    val parent = c.parts[if (front) "hood" else "deck"] ?: return null
    if (parent.hinge == null || parent.free || parent.off) return null
    val pp = computePartLocalPose(sim, c, parent)
    val rx = pp.rot.x
    val dz = m.pz - parent.pz
    val dy = m.py - parent.py
    val sa = sin(rx)
    val ca = cos(rx)
    m.changed = true
    m.lastPose = doubleArrayOf(m.px, pp.y + dy * ca - dz * sa, pp.z + dz * ca + dy * sa)
    return LocalPose(
        RenderVector3(m.px, pp.y + dy * ca - dz * sa, pp.z + dz * ca + dy * sa),
        RenderVector3(rx, 0.0, 0.0),
    )
}

/**
 * Per-presentation allocator/caching state for dynamic mesh ids. Lives on the
 * presentation instance (never global), so tests with two presentations stay
 * independent and deterministic.
 */
class IronYardMeshTracker {
    private val ids = HashMap<String, Int>()
    private val sentGeometry = HashSet<Int>()
    private var nextId = 1_000

    /** Number of distinct allocated mesh ids (diagnostics / soak assertions). */
    val allocatedCount: Int get() = ids.size

    fun id(key: String): Int = ids.getOrPut(key) { nextId++ }

    fun needsGeometry(id: Int, geometryDirty: Boolean, fullRefresh: Boolean): Boolean =
        fullRefresh || geometryDirty || id !in sentGeometry

    fun markSent(id: Int) {
        sentGeometry.add(id)
    }
}

/** Rounds Float32 vertex data to 1e-5 so JSON carries ~7-char numbers, not 19-char Doubles. */
private fun roundWireCoord(v: Float): Double = Math.round(v.toDouble() * 100_000.0) / 100_000.0

/**
 * Builds `ironYardScene.meshes` entries for:
 * - active procedural tuning parts (`CarPart.built`, geometry cached by mesh id);
 * - flying loose built parts while they are in the debris window;
 * - dented stock body panels (`CarPart.mesh`, suppressed base geometry on client);
 * - deformed trash mesh families (`IronYardProps.fams` with `changed`).
 *
 * When `positions` is empty, geometry for [RenderIronYardMesh.id] was sent before
 * and the client reuses its cached GPU model. For stock parts and prop families an
 * entry is only present while deformed, so dropping the entry restores the base mesh.
 *
 * Wire economy (JSON Lines, 8 MiB client line cap):
 * - vertex `positions` are sent only when `sendGeo` (dirty or forced full sync) and
 *   rounded to 1e-5; coalescing never drops them thanks to `mergeIronYardSnapshots`;
 * - `normals` are never sent: the native client computes smooth normals from the
 *   deformed positions (which also shades dents correctly instead of base normals);
 * - `indices` are sent only for procedural `built` parts (`sendIndices = true`);
 *   stock panels and trash families (`id` in `1_000_000 until 3_000_000`) reuse the
 *   IYS1 base geometry indices already present on the client.
 */
fun IronYardVisuals.buildMeshes(
    sim: IronYardSimulation,
    tracker: IronYardMeshTracker,
    tick: Long,
    sequence: Long,
    forceFullGeometry: Boolean = false,
): List<RenderIronYardMesh> {
    val fullRefresh = forceFullGeometry || sequence <= 1L
    val out = ArrayList<RenderIronYardMesh>()
    val deg = IronYardMath.DEG
    val zero = RenderVector3(0.0, 0.0, 0.0)
    val unit = RenderVector3(1.0, 1.0, 1.0)

    fun add(
        id: Int,
        objectIndex: Int,
        pos: RenderVector3,
        rot: RenderVector3,
        scale: RenderVector3,
        color: String,
        emissive: Double,
        alpha: Double,
        blend: Boolean,
        v: FloatArray,
        indices: IntArray?,
        sendIndices: Boolean,
        dirty: Boolean,
    ) {
        val sendGeo = tracker.needsGeometry(id, dirty, fullRefresh)
        out += RenderIronYardMesh(
            id = id,
            objectIndex = objectIndex,
            positions = if (sendGeo) List(v.size) { roundWireCoord(v[it]) } else emptyList(),
            normals = emptyList(),
            indices = if (sendGeo && sendIndices && indices != null) indices.toList() else emptyList(),
            visible = true,
            color = color,
            emissive = emissive,
            alpha = alpha,
            blend = blend,
            position = pos,
            rotation = rot,
            scale = scale,
        )
        if (sendGeo) tracker.markSent(id)
    }

    for (c in sim.cars) {
        if (!c.active) continue
        val rootIndex = c.sceneCar.rootObjectIndex
        for (p in c.parts.values) {
            if (p.built.isNotEmpty() && !p.off && !p.free) {
                // Wheel rims are authored relative to the wheel center and must
                // spin/steer/scale with their wheel group (`world[wheel]`).
                val rimWheelKey = if (p.key.startsWith("mod_rimwheel")) {
                    p.key.removePrefix("mod_rim")
                } else null
                val wheelPart = rimWheelKey?.let { c.parts[it] }
                    ?.takeIf { it.objectIndex >= 0 && !it.free }
                // Match `buildObjects` override priority: hitch pose wins over
                // an individual hinge when a child rides on a parent hood/deck.
                val hp = hitchPose(sim, c, p)
                val pose = hp ?: if (p.hinge != null) {
                    computePartLocalPose(sim, c, p)
                } else {
                    val sh = p.shift
                    LocalPose(
                        RenderVector3(p.px + (sh?.x ?: 0.0), p.py + (sh?.y ?: 0.0), p.pz + (sh?.z ?: 0.0)),
                        RenderVector3(p.rx / deg, p.ry / deg, (p.rz + (sh?.twist ?: 0.0)) / deg),
                    )
                }
                for ((j, entry) in p.built.withIndex()) {
                    val (material, dm) = entry
                    val id = tracker.id("built:${c.i}:${p.key}:$j")
                    val dirty = dm.changed
                    dm.changed = false
                    val parentIndex = if (wheelPart != null) wheelPart.objectIndex else rootIndex
                    val localPos = if (wheelPart != null) {
                        RenderVector3(p.px, p.py, p.pz)
                    } else {
                        pose.pos
                    }
                    val localRot = if (wheelPart != null) RenderVector3(0.0, 0.0, 0.0) else pose.rot
                    add(
                        id = id,
                        objectIndex = parentIndex,
                        pos = localPos,
                        rot = localRot,
                        scale = RenderVector3(1.0, 1.0, 1.0),
                        color = materialColor(material, IronYardPalette.colorForPart(c, p.key)),
                        emissive = if (material.contains("Signal") || material.contains("Brake")) 0.35 else 0.0,
                        alpha = 1.0,
                        blend = false,
                        v = dm.v,
                        indices = dm.indices,
                        sendIndices = true,
                        dirty = dirty,
                    )
                }
            }
            val stock = p.mesh
            val bend = p.bend
            if (stock != null && bend != null && !p.free && !p.off && p.objectIndex >= 0) {
                add(
                    id = 1_000_000 + p.objectIndex,
                    objectIndex = p.objectIndex,
                    pos = RenderVector3(0.0, 0.0, 0.0),
                    rot = RenderVector3(0.0, 0.0, 0.0),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    color = IronYardPalette.colorForPart(c, p.key),
                    emissive = 0.0,
                    alpha = 1.0,
                    blend = false,
                    v = bend.shown,
                    indices = stock.indices,
                    sendIndices = false,
                    dirty = true,
                )
            } else if (stock != null && stock.dented && !p.free && !p.off && p.objectIndex >= 0) {
                val dirty = stock.changed
                stock.changed = false
                add(
                    id = 1_000_000 + p.objectIndex,
                    objectIndex = p.objectIndex,
                    pos = RenderVector3(0.0, 0.0, 0.0),
                    rot = RenderVector3(0.0, 0.0, 0.0),
                    scale = RenderVector3(1.0, 1.0, 1.0),
                    color = IronYardPalette.colorForPart(c, p.key),
                    emissive = 0.0,
                    alpha = 1.0,
                    blend = false,
                    v = stock.v,
                    indices = stock.indices,
                    sendIndices = false,
                    dirty = dirty,
                )
            }
        }

        // Procedural crash/build FX: boost flame attached to the car root,
        // standalone spark streaks and glass shard bursts in world space.
        if (!sim.dry && c.boost && sim.scene.objectsByName.containsKey("N2O${c.i}")) {
            add(
                id = 3_000_000 + c.i * 10,
                objectIndex = rootIndex,
                pos = zero,
                rot = zero,
                scale = unit,
                color = IronYardPalette.colorForFx("N2O"),
                emissive = 1.0,
                alpha = 0.85,
                blend = true,
                v = n2oFlamePositions(c, sim.clock),
                indices = null,
                sendIndices = true,
                dirty = true,
            )
        }
        val sp = c.spark
        if (sp != null && sim.scene.objectsByName.containsKey("Sparks${c.i}")) {
            val u = sim.time - sp.t
            if (u in 0.0..0.56) {
                add(
                    id = 3_000_000 + c.i * 10 + 1,
                    objectIndex = -1,
                    pos = RenderVector3(sp.x, 0.0, sp.z),
                    rot = zero,
                    scale = unit,
                    color = IronYardPalette.colorForFx("Sparks"),
                    emissive = 1.0,
                    alpha = 1.0,
                    blend = true,
                    v = sparkPositions(c, sp, u),
                    indices = null,
                    sendIndices = true,
                    dirty = true,
                )
            }
        }
        val sh = c.shards
        if (sh != null && sim.scene.objectsByName.containsKey("Shards${c.i}")) {
            val u = sim.time - sh.t
            if (u in 0.0..1.25) {
                add(
                    id = 3_000_000 + c.i * 10 + 2,
                    objectIndex = -1,
                    pos = RenderVector3(sh.x, sh.y, sh.z),
                    rot = zero,
                    scale = unit,
                    color = IronYardPalette.colorForFx("Shards"),
                    emissive = 0.1,
                    alpha = 1.0,
                    blend = true,
                    v = shardPositions(sh, u),
                    indices = null,
                    sendIndices = true,
                    dirty = true,
                )
            }
        }
    }

    // Flying loose debris: procedural tuning parts use their built meshes;
    // dented stock parts keep their deformed geometry as cached dynamic meshes.
    for (f in sim.props.loose) {
        if (f.age > 5.5) continue
        val c = f.car
        if (!c.active) continue
        if (f.piece.built.isEmpty()) {
            val stock = f.piece.mesh ?: continue
            if (!stock.dented) continue
            val dirty = stock.changed
            stock.changed = false
            val glass = Regex("^(wind|rear|port)").containsMatchIn(f.piece.key)
            add(
                id = 1_000_000 + f.piece.objectIndex,
                objectIndex = f.piece.objectIndex,
                pos = zero,
                rot = zero,
                scale = unit,
                color = IronYardPalette.colorForPart(c, f.piece.key),
                emissive = IronYardPalette.emissiveForPart(c, f.piece.key),
                alpha = if (glass) c.paintAlpha(f.piece.key) / 100.0 else 1.0,
                blend = glass,
                v = stock.v,
                indices = stock.indices,
                sendIndices = false,
                dirty = dirty,
            )
            continue
        }
        val x = f.x - c.X
        val z = f.z - c.Z
        val sA = sin(c.A)
        val bA = cos(c.A)
        val flat = if (Regex("door|fender|quarter").containsMatchIn(f.piece.key)) 90.0 else 0.0
        val Y = f.y - c.hop + c.sink
        val sp = sin(c.pitch / deg)
        val cp = cos(c.pitch / deg)
        val sr = sin(c.roll / deg)
        val cr = cos(c.roll / deg)
        val U = x * bA - z * sA
        val V = x * sA + z * bA
        val W = Y * cp + V * sp
        val tilt = if (f.tire) f.spinX else if (f.rest != 0) 0.0 else
            sin(f.age * 4) * 1.34 * IronYardMath.clip((f.y - 5) / 28, 0.0, 1.0)
        val ang = f.angle - c.A
        val lx = U * cr + W * sr
        val ly = W * cr - U * sr
        val lz = V * cp - Y * sp
        val rx = atan2(sin(tilt), cos(ang) * cos(tilt)) - c.pitch / deg
        val ry = asin(IronYardMath.clip(sin(ang) * cos(tilt), -1.0, 1.0))
        val rz = atan2(-sin(ang) * sin(tilt), cos(ang)) +
            ((if (f.tire) 0.0 else if (f.rest != 0) flat else
                flat + sin(f.age * 6) * 130 * IronYardMath.clip((f.y - 4) / 30, 0.0, 1.0)) - c.roll) / deg
        for ((j, entry) in f.piece.built.withIndex()) {
            val (material, dm) = entry
            add(
                id = tracker.id("built:${c.i}:${f.piece.key}:$j"),
                objectIndex = c.sceneCar.rootObjectIndex,
                pos = RenderVector3(lx, ly, lz),
                rot = RenderVector3(rx, ry, rz),
                scale = RenderVector3(1.0, 1.0, 1.0),
                color = materialColor(material, IronYardPalette.colorForPart(c, f.piece.key)),
                emissive = 0.0,
                alpha = 1.0,
                blend = false,
                v = dm.v,
                indices = dm.indices,
                sendIndices = true,
                dirty = dm.changed,
            )
            dm.changed = false
        }
    }

    // Deformed trash mesh families (`f.v` in world/root space for Trash roots at origin).
    for (fam in sim.props.fams) {
        if (!fam.changed) continue
        val so = fam.sceneObject
        add(
            id = 2_000_000 + so.index,
            objectIndex = so.index,
            pos = RenderVector3(0.0, 0.0, 0.0),
            rot = RenderVector3(0.0, 0.0, 0.0),
            scale = RenderVector3(1.0, 1.0, 1.0),
            color = IronYardPalette.colorForProp(so.name),
            emissive = 0.0,
            alpha = 1.0,
            blend = false,
            v = fam.v,
            indices = sim.scene.geometryFor(so)?.indices,
            sendIndices = false,
            dirty = fam.uploadDirty,
        )
        fam.uploadDirty = false
    }

    return out
}

private fun materialColor(material: String, fallback: String): String {
    if (material.startsWith("#")) return material
    return when {
        material.contains("Alloy") || material.contains("Chrome") -> "#9aa3ab"
        material.contains("Signal") || material.contains("Amber") -> "#ffb347"
        material.contains("Ice") -> "#bfe9ff"
        material.contains("Brake") -> "#e0203a"
        material.contains("Bronze") -> "#8a6a3f"
        material.contains("Ivory") -> "#f3ead6"
        material.contains("Graphite") -> "#2b2f33"
        material.contains("Intake") || material.contains("Black") -> "#1c1f22"
        else -> fallback
    }
}

/**
 * Procedural N2O flame cones in car-root-local space (stock exhaust tips sit at
 * `(±33, 11, -126.7)` for `tip1`/`tip-1`). The tiny `r=2.35, len≈26` cones from the
 * physics-unit port foreshortened to ~62 visible pixels behind the bumper from the
 * chase camera; radius/length below are tuned for IYS1 scene units (car length ~257).
 */
private fun n2oFlamePositions(c: IronYardCar, clock: Double): FloatArray {
    val pattern = c.cfg[11]
    val cnt = if (pattern >= 0) pattern % 3 + 1 else 1
    val exhaust = c.parts["mod_exhaust"]
    val tip = c.parts["tip1"]
    val cut = exhaust?.free == true || (exhaust == null && c.parts["tip1"]?.free == true)
    val out = FloatArray(432)
    var o = 0
    for (side in intArrayOf(-1, 1)) {
        for (m in 0..2) {
            val baseX = when {
                pattern < 0 -> c.w - 14.0
                pattern < 5 -> c.w - 10.0
                else -> 10.0
            }
            val step = if (pattern % 3 == 2) 6.1 else 7.3
            val dir = if (pattern < 5) 1.0 else -1.0
            val x = side * (baseX - m * step * dir)
            val z = tip?.let { it.pz + (if (pattern < 0) -0.5 else -2.0 - pattern * 0.3) }
                ?: (-c.l - (if (pattern < 0) 8.0 else 13.0 + pattern * 0.45))
            val y = (tip?.py ?: (c.r - 7.0)) + 2.5
            val r = if (m < cnt && !cut) 4.6 else 0.0
            val len = r * (13.0 + 2.5 * sin(clock * 42.0 + side + m))
            for (j in 0 until 8) {
                val a = j * PI / 4.0
                val b = a + PI / 4.0
                out[o++] = (x + r * cos(a)).toFloat()
                out[o++] = (y + r * sin(a)).toFloat()
                out[o++] = z.toFloat()
                out[o++] = (x + r * cos(b)).toFloat()
                out[o++] = (y + r * sin(b)).toFloat()
                out[o++] = z.toFloat()
                out[o++] = x.toFloat()
                out[o++] = (y + r * .7).toFloat()
                out[o++] = (z - len).toFloat()
            }
        }
    }
    return out
}

/** Procedural glass shard burst in world space (32 independent shard triangles). */
private fun shardPositions(sh: IronYardCar.Shards, u: Double): FloatArray {
    val out = FloatArray(32 * 9)
    var o = 0
    for (i in 0 until 32) {
        val a = i * 2.4
        val r = (52 + (i % 8) * 23) * u
        val X = u * sh.vx + sin(a) * r
        val Y = max(1 - sh.y, u * (65 + (i % 6) * 36 - 290 * u))
        val Z = sh.vz * u + cos(a) * r
        val f = (1.8 + i % 4) * min(1.0, 4 * (1.25 - u))
        val b = a + u * (9 + i % 9)
        out[o++] = (X + cos(b) * f).toFloat()
        out[o++] = Y.toFloat()
        out[o++] = (Z + sin(b) * f).toFloat()
        out[o++] = (X - sin(b) * f).toFloat()
        out[o++] = (Y + f * cos(b * 1.5)).toFloat()
        out[o++] = (Z + cos(b) * f).toFloat()
        out[o++] = (X - cos(b) * f).toFloat()
        out[o++] = Y.toFloat()
        out[o++] = (Z - sin(b) * f).toFloat()
    }
    return out
}

/** Procedural spark streaks in spark-origin-local space (`position = {x, 0, z}`). */
private fun sparkPositions(c: IronYardCar, sp: IronYardCar.Spark, u: Double): FloatArray {
    val out = FloatArray(26 * 9)
    var o = 0
    for (j in 0 until 26) {
        val life = .29 + .043 * (j % 7)
        val k = IronYardMath.clip(1 - u / life, 0.0, 1.0)
        val a = j * 2.4 + c.i
        val side = if (sp.graze) -sign(sp.slide) * (.7 + .45 * sin(a)) else sin(a)
        val outwards = if (sp.graze) .28 * cos(a) else cos(a) * .7
        val dx = if (sp.low) -sin(c.A) + .26 * sin(a) else side * sp.nz + outwards * sp.nx
        val dz = if (sp.low) -cos(c.A) + .25 * cos(a) else -side * sp.nx + outwards * sp.nz
        val speed = (145 + 54 * (j % 5)) * IronYardMath.clip(sqrt(sp.f), .6, 1.48)
        val l = speed * u
        val b = (if (sp.low) 4.0 else 31.0) + (98 + 44 * (j % 6)) * u - 490 * u * u
        val y = 1 + abs(b) * (if (b < 0) .24 else 1.0)
        val len = k * (10 + speed * .046)
        val wide = (1.4 + sp.f) * k
        out[o++] = (l * dx).toFloat()
        out[o++] = y.toFloat()
        out[o++] = (l * dz).toFloat()
        out[o++] = ((l - len) * dx).toFloat()
        out[o++] = (y - (98 + 44 * (j % 6) - 980 * u) * k * .046).toFloat()
        out[o++] = ((l - len) * dz).toFloat()
        out[o++] = (l * dx + wide * dz).toFloat()
        out[o++] = (y + wide).toFloat()
        out[o++] = (l * dz - wide * dx).toFloat()
    }
    return out
}
