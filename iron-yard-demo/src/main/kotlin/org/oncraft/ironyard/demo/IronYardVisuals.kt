package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderIronYardMesh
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
        // Active N2O flame, sparks and shard bursts use the authored scene FX meshes
        // (base visible=false, so omitting them on the next frame hides them again).
        for (c in sim.cars) {
            if (!c.active) continue
            val n2o = sim.scene.objectsByName["N2O${c.i}"]
            if (n2o != null && (c.boost || c.lit)) {
                val tip = c.parts["tip1"] ?: c.parts["tip-1"]
                val tx = if (tip != null && !tip.free && !tip.off) tip.px else 0.0
                val ty = if (tip != null && !tip.free && !tip.off) tip.py else c.r * 0.5
                val tz = if (tip != null && !tip.free && !tip.off) tip.pz else -c.l * 0.85
                val flicker = 3.2 + 0.7 * sin(sim.time * 70.0)
                out += RenderIronYardObject(
                    index = n2o.index,
                    position = RenderVector3(tx, ty, tz - 2.0),
                    rotation = RenderVector3(0.0, 0.0, 0.0),
                    scale = RenderVector3(flicker, flicker * 0.6, flicker * 1.5),
                    visible = true,
                    color = IronYardPalette.colorForFx("N2O"),
                    emissive = 1.0,
                    alpha = 0.85,
                    blend = true,
                )
            }
            val sparkObj = sim.scene.objectsByName["Sparks${c.i}"]
            val sp = c.spark
            if (sparkObj != null && sp != null) {
                val age = sim.time - sp.t
                if (age in 0.0..0.55) {
                    val sc = (0.55 - age) * 900.0 * sp.f.coerceIn(0.2, 1.0)
                    out += RenderIronYardObject(
                        index = sparkObj.index,
                        position = RenderVector3(sp.x, if (sp.low) 14.0 else 28.0, sp.z),
                        rotation = RenderVector3(0.0, age * 9.0, age * 5.0),
                        scale = RenderVector3(sc, sc, sc),
                        visible = true,
                        color = IronYardPalette.colorForFx("Sparks"),
                        emissive = 1.4,
                        alpha = (1.0 - age / 0.55).coerceIn(0.0, 1.0),
                        blend = true,
                    )
                }
            }
            val shardObj = sim.scene.objectsByName["Shards${c.i}"]
            val sh = c.shards
            if (shardObj != null && sh != null) {
                val age = sim.time - sh.t
                if (age in 0.0..1.25) {
                    val sc = 9.0 + 4.0 * (1.0 - age / 1.25)
                    out += RenderIronYardObject(
                        index = shardObj.index,
                        position = RenderVector3(sh.x, sh.y, sh.z),
                        rotation = RenderVector3(age * 5.0, age * 7.0, age * 3.0),
                        scale = RenderVector3(sc, sc, 1.0),
                        visible = true,
                        color = IronYardPalette.colorForFx("Shards"),
                        emissive = 0.1,
                        alpha = (1.0 - age / 1.25).coerceIn(0.0, 1.0),
                        blend = true,
                    )
                }
            }
            // Non-hinged parts shifted by impacts (`p.shift`) still move in pose.
            for (p in c.parts.values) {
                val s = p.shift
                if (s != null && p.hinge == null && !p.free && !p.off) {
                    out += RenderIronYardObject(
                        index = p.objectIndex,
                        position = RenderVector3(p.px + s.x, p.py + s.y, p.pz + s.z),
                        rotation = RenderVector3(0.0, 0.0, s.twist / IronYardMath.DEG),
                        scale = RenderVector3(1.0, 1.0, 1.0),
                        visible = true,
                        color = IronYardPalette.colorForPart(c, p.key),
                        emissive = IronYardPalette.emissiveForPart(c, p.key),
                        alpha = 1.0,
                        blend = false,
                    )
                }
            }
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
 */
fun IronYardVisuals.buildMeshes(
    sim: IronYardSimulation,
    tracker: IronYardMeshTracker,
    tick: Long,
    sequence: Long,
    forceFullGeometry: Boolean = false,
): List<RenderIronYardMesh> {
    val fullRefresh = forceFullGeometry || sequence <= 1L || (tick > 0L && tick % 120L == 0L)
    val out = ArrayList<RenderIronYardMesh>()
    val deg = IronYardMath.DEG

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
        normals: FloatArray?,
        dirty: Boolean,
    ) {
        val sendGeo = tracker.needsGeometry(id, dirty, fullRefresh)
        out += RenderIronYardMesh(
            id = id,
            objectIndex = objectIndex,
            positions = if (sendGeo) List(v.size) { v[it].toDouble() } else emptyList(),
            normals = if (sendGeo && normals != null && normals.size == v.size) {
                List(normals.size) { normals[it].toDouble() }
            } else {
                emptyList()
            },
            indices = if (sendGeo && indices != null) indices.toList() else emptyList(),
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
                        normals = dm.n,
                        dirty = dirty,
                    )
                }
            }
            val stock = p.mesh
            if (stock != null && stock.dented && !p.free && !p.off && p.objectIndex >= 0) {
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
                    normals = stock.n,
                    dirty = dirty,
                )
            }
        }
    }

    // Flying loose debris that belongs to procedural tuning parts.
    for (f in sim.props.loose) {
        if (f.piece.built.isEmpty() || f.age > 5.5) continue
        val c = f.car
        if (!c.active) continue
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
                normals = dm.n,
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
            normals = fam.nv,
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
