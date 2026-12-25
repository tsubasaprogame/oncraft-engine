package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Props, trash debris, flying loose parts, explosions and oil slicks. */
class IronYardProps(private val sim: IronYardSimulation) {
    private val rng get() = sim.rng

    class Body(
        val kind: String,
        var sceneObject: SceneObject?,
        val C: DoubleArray,
        val V: DoubleArray = DoubleArray(3),
        var Q: DoubleArray,
        val W: DoubleArray = DoubleArray(3),
        val he: DoubleArray,
        val off: DoubleArray,
        val m: Double,
        val ownerProp: PropRuntime? = null,
        val ownerPiece: PieceRuntime? = null,
        val ownerFam: Fam? = null,
    ) {
        val r: Double = when (kind) {
            "bit" -> max(he[0], he[2]) + 1.0
            "prop" -> hypot(he[0], he[2]) * 0.8
            else -> max(he[0], max(he[1], he[2])) * 0.8
        }
        var awake: Boolean = false
        var sleep: Double = 0.0
        var ground: Boolean = false
        var dirty: Boolean = false
        // render pose written by drawProps
        var posX: Double = 0.0
        var posY: Double = 0.0
        var posZ: Double = 0.0
        var rotX: Double = 0.0
        var rotY: Double = 0.0
        var rotZ: Double = 1.0
        // trash bit payload
        var ids: IntArray? = null
        var offs: FloatArray? = null
        var C0: DoubleArray? = null
    }

    class PieceRuntime(val scenePiece: ScenePropPiece, val key: String) {
        val R0: DoubleArray = IronYardMath.eul(scenePiece.rx, scenePiece.ry, scenePiece.rz)
        val bc: DoubleArray
        val he: DoubleArray
        val vol: Double
        val p0 = doubleArrayOf(scenePiece.px, scenePiece.py, scenePiece.pz)
        var body: Body? = null
        var moved: Boolean = false
        init {
            val b = scenePiece.bounds
            bc = doubleArrayOf((b[0] + b[3]) / 2.0, (b[1] + b[4]) / 2.0, (b[2] + b[5]) / 2.0)
            he = doubleArrayOf(max(1.0, (b[3] - b[0]) / 2.0), max(1.0, (b[4] - b[1]) / 2.0), max(1.0, (b[5] - b[2]) / 2.0))
            vol = he[0] * he[1] * he[2]
        }
    }

    class PropRuntime(val sceneProp: SceneProp) {
        val type: String = sceneProp.type
        val t: IronYardData.PropType = IronYardData.propTypes[type] ?: error("unknown prop $type")
        val p0 = doubleArrayOf(sceneProp.px, sceneProp.py, sceneProp.pz)
        val r0 = doubleArrayOf(sceneProp.rx, sceneProp.ry, sceneProp.rz)
        val Q0: DoubleArray = IronYardMath.eul(r0[0], r0[1], r0[2])
        val pieces: List<PieceRuntime> = sceneProp.pieces.map { PieceRuntime(it, it.key) }
        val off: DoubleArray
        val he: DoubleArray
        val vol: Double
        var hp: Double = t.hp
        var broken: Boolean = false
        var moved: Boolean = false
        var body: Body? = null
        // render state
        var posX = p0[0]; var posY = p0[1]; var posZ = p0[2]
        var rotX = r0[0]; var rotY = r0[1]; var rotZ = r0[2]

        init {
            val lo = doubleArrayOf(1e9, 1e9, 1e9)
            val hi = doubleArrayOf(-1e9, -1e9, -1e9)
            for (q in pieces) {
                for (k in 0 until 8) {
                    val c = IronYardMath.app(
                        q.R0,
                        q.bc[0] + (if (k and 1 != 0) 1 else -1) * q.he[0],
                        q.bc[1] + (if (k and 2 != 0) 1 else -1) * q.he[1],
                        q.bc[2] + (if (k and 4 != 0) 1 else -1) * q.he[2],
                    )
                    for (i in 0 until 3) {
                        // Piece-local offset q.p0 (relative to prop root), NOT prop
                        // scene position p0: `off` is local to root and is later
                        // added to p0 in body.C = p0 + Q*off. Adding p0 here used to
                        // put every intact prop's physics body near 2*p0 (outside
                        // the arena) while its mesh rendered at p0.
                        lo[i] = min(lo[i], c[i] + q.p0[i])
                        hi[i] = max(hi[i], c[i] + q.p0[i])
                    }
                }
            }
            if (pieces.isEmpty()) {
                for (i in 0 until 3) { lo[i] = -10.0; hi[i] = 10.0 }
            }
            off = DoubleArray(3) { (lo[it] + hi[it]) / 2.0 }
            he = DoubleArray(3) { max(2.0, (hi[it] - lo[it]) / 2.0) }
            vol = pieces.sumOf { it.vol }.let { if (it == 0.0) 1.0 else it }
        }
    }

    class Fam(val sceneObject: SceneObject, val v: FloatArray, val base: FloatArray, val nv: FloatArray?, val nb: FloatArray?) {
        var dirty = false
        var changed = false
        /** Geometry changed (or reset) since the last visual export. */
        var uploadDirty = false
    }

    class Loose(
        val piece: CarPart,
        val car: IronYardCar,
        val tire: Boolean,
        val panel: Boolean,
        var x: Double, var z: Double, var y: Double,
        var vx: Double, var vz: Double, var vy: Double,
        var angle: Double, var spin: Double,
    ) {
        var spinX = 0.0
        var lock = 0.0
        var rad = 9.0
        /** Loose-part mass in car-mass units (wheel with steel rim heavier than a sheet door). */
        var mass = if (tire) 0.05 else if (panel) 0.035 else 0.024
        var age = 0.0
        var rest = 0
        // render pose
        var posX = 0.0; var posY = 0.0; var posZ = 0.0
        var rotX = 0.0; var rotY = 0.0; var rotZ = 0.0
        var visible = true
    }

    class Blast(val k: Int, val x: Double, val z: Double, val t0: Double) {
        var fireDone = false
        var smokeDone = false
        var scorchDone = false
    }

    class Slick(val k: Int, val x: Double, val z: Double, val t0: Double, val r: Double) {
        var done = false
    }

    private class QueueEntry(val t: Double, val x: Double, val z: Double, val src: IronYardCar?)

    val props: List<PropRuntime> = sceneProps(sim.scene)
    val live: MutableList<Body> = ArrayList()
    val bits: MutableList<Body> = ArrayList()
    val fams: MutableList<Fam> = ArrayList()
    val blasts: MutableList<Blast> = ArrayList()
    val slicks: MutableList<Slick> = ArrayList()
    val loose: MutableList<Loose> = ArrayList()
    private val queue: MutableList<QueueEntry> = ArrayList()
    val fxPool: Map<String, List<SceneObject>> = sim.scene.fxPools
    var propRootVisible = true
    var trashRootVisible = true
    private var blastN = 0
    private var oilN = 0
    private var lastClank = -9.0
    /** Display state of FX pool objects updated by drawProps. */
    val fxState: MutableMap<Int, FxDisplay> = HashMap()

    class FxDisplay(val sceneObject: SceneObject) {
        var visible = false
        var x = 0.0; var y = 0.0; var z = 0.0
        var sx = 1.0; var sy = 1.0; var sz = 1.0
        var rx = 0.0; var ry = 0.0; var rz = 0.0
        var alpha = 255.0
    }

    init {
        initTrash()
        for (list in fxPool.values) for (o in list) fxState[o.index] = FxDisplay(o)
    }

    private fun sceneProps(scene: IronYardScene): List<PropRuntime> =
        scene.props.filter { IronYardData.propTypes.containsKey(it.type) }.map { PropRuntime(it) }

    private fun initTrash() {
        val scene = sim.scene
        for (o in scene.trashObjects) {
            val g = scene.geometryFor(o) ?: continue
            if (g.indices.isEmpty() || g.positions.isEmpty()) continue
            val n = g.vertexCount
            val par = IntArray(n) { it }
            fun find(i0: Int): Int {
                var i = i0
                while (par[i] != i) {
                    par[i] = par[par[i]]
                    i = par[i]
                }
                return i
            }
            var i = 0
            while (i < g.indices.size) {
                val a = find(g.indices[i])
                par[find(g.indices[i + 1])] = a
                par[find(g.indices[i + 2])] = a
                i += 3
            }
            val groups = LinkedHashMap<Int, MutableList<Int>>()
            for (v in 0 until n) {
                val r = find(v)
                groups.getOrPut(r) { ArrayList() } += v
            }
            val fam = Fam(o, g.positions.copyOf(), g.positions.copyOf(), g.normals.copyOf(), g.normals.copyOf())
            fams += fam
            for (ids in groups.values) {
                var cx = 0.0; var cy = 0.0; var cz = 0.0
                for (vi in ids) {
                    cx += g.positions[vi * 3]
                    cy += g.positions[vi * 3 + 1]
                    cz += g.positions[vi * 3 + 2]
                }
                cx /= ids.size; cy /= ids.size; cz /= ids.size
                val off = FloatArray(ids.size * 3)
                var hx = 0.0; var hy = 0.0; var hz = 0.0
                ids.forEachIndexed { j, vi ->
                    val x = g.positions[vi * 3] - cx
                    val y = g.positions[vi * 3 + 1] - cy
                    val z = g.positions[vi * 3 + 2] - cz
                    off[j * 3] = x.toFloat()
                    off[j * 3 + 1] = y.toFloat()
                    off[j * 3 + 2] = z.toFloat()
                    hx = max(hx, abs(x)); hy = max(hy, abs(y)); hz = max(hz, abs(z))
                }
                val bit = Body(
                    "bit", null,
                    doubleArrayOf(cx, cy, cz),
                    Q = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0),
                    he = doubleArrayOf(hx, max(0.5, hy), hz),
                    off = doubleArrayOf(0.0, 0.0, 0.0),
                    m = 0.002,
                    ownerFam = fam,
                )
                bit.ids = ids.toIntArray()
                bit.offs = off
                bit.C0 = doubleArrayOf(cx, cy, cz)
                bits += bit
            }
        }
    }

    fun resetProps(demo: Boolean) {
        if (sim.dry) return
        propRootVisible = !(demo && sim.mode != IronYardSimulation.Mode.SHOP)
        trashRootVisible = propRootVisible
        live.clear()
        queue.clear()
        loose.clear()
        for (p in props) {
            p.broken = false
            p.hp = p.t.hp
            val c = IronYardMath.app(p.Q0, p.off)
            val body = Body(
                "prop", sim.scene.objects[p.sceneProp.objectIndex],
                doubleArrayOf(p.p0[0] + c[0], p.p0[1] + c[1], p.p0[2] + c[2]),
                Q = p.Q0.copyOf(),
                he = p.he.copyOf(), off = p.off.copyOf(), m = p.t.mass,
                ownerProp = p,
            )
            p.body = body
            live += body
            if (p.moved) {
                p.posX = p.p0[0]; p.posY = p.p0[1]; p.posZ = p.p0[2]
                p.rotX = p.r0[0]; p.rotY = p.r0[1]; p.rotZ = p.r0[2]
                p.moved = false
            }
            for (q in p.pieces) {
                if (q.moved) {
                    q.moved = false
                }
                q.body = null
            }
        }
        for (f in fams) {
            if (f.changed) {
                f.base.copyInto(f.v)
                if (f.nv != null && f.nb != null) f.nb.copyInto(f.nv)
                f.changed = false
                f.uploadDirty = true
            }
            f.dirty = false
        }
        for (b in bits) {
            b.C0!!.copyInto(b.C)
            b.V.fill(0.0)
            b.W.fill(0.0)
            b.Q[0] = 1.0; b.Q[1] = 0.0; b.Q[2] = 0.0
            b.Q[3] = 0.0; b.Q[4] = 1.0; b.Q[5] = 0.0
            b.Q[6] = 0.0; b.Q[7] = 0.0; b.Q[8] = 1.0
            b.awake = false
            b.sleep = 0.0
            b.dirty = false
        }
        for (d in fxState.values) d.visible = false
        blasts.clear()
        slicks.clear()
    }

    fun wake(b: Body) {
        if (!b.awake) {
            b.awake = true
            b.sleep = 0.0
        }
    }

    private fun integrate(b: Body, h: Double) {
        val V = b.V
        val W = b.W
        val C = b.C
        V[1] -= 640.0 * h
        C[0] += V[0] * h
        C[1] += V[1] * h
        C[2] += V[2] * h
        val w = hypot(W[0], hypot(W[1], W[2]))
        if (w > 1e-4) b.Q = IronYardMath.ortho(
            IronYardMath.mul(IronYardMath.rotM(W[0] / w, W[1] / w, W[2] / w, min(w * h, 0.5)), b.Q),
        )
        val Q = b.Q
        val e = b.he
        val low = C[1] - (abs(Q[3]) * e[0] + abs(Q[4]) * e[1] + abs(Q[5]) * e[2])
        val R = hypot(C[0], C[2])
        val lim = 1136.0 - b.r
        if (R > lim) {
            val nx = C[0] / R
            val nz = C[2] / R
            val vn = V[0] * nx + V[2] * nz
            C[0] = nx * lim
            C[2] = nz * lim
            if (vn > 0) {
                V[0] -= 1.35 * vn * nx
                V[2] -= 1.35 * vn * nz
                W[1] += (rng.next() - 0.5) * vn * 0.02
            }
        }
        b.ground = low <= 0.05
        if (low < 0) {
            C[1] -= low
            if (V[1] < 0) V[1] = if (V[1] < -70) -V[1] * (if (b.kind == "bit") 0.32 else 0.24) else 0.0
            val fr = exp(-(if (b.kind == "bit") 4.2 else 3.1) * h)
            V[0] *= fr
            V[2] *= fr
            var best = -1.0
            var axis = 0
            for (i in 0 until 3) {
                val u = abs(Q[3 + i]) / (e[i] + 4.0)
                if (u > best) {
                    best = u
                    axis = i
                }
            }
            val dx = Q[axis]
            val dy = Q[3 + axis]
            val dz = Q[6 + axis]
            val s = if (dy < 0) -1.0 else 1.0
            W[0] += -dz * s * 36.0 * h
            W[2] += dx * s * 36.0 * h
            val wd = exp(-5.5 * h)
            W[0] *= wd
            W[1] *= exp(-3.5 * h)
            W[2] *= wd
        }
        if (b.ground && hypot(V[0], hypot(V[1], V[2])) < 6 && hypot(W[0], hypot(W[1], W[2])) < 0.35) {
            b.sleep += h
            if (b.sleep > 0.4) {
                b.awake = false
                V.fill(0.0)
                W.fill(0.0)
            }
        } else {
            b.sleep = 0.0
        }
        b.dirty = true
    }

    private fun carHit(c: IronYardCar, b: Body) {
        val dx = b.C[0] - c.x
        val dz = b.C[2] - c.z
        val reach = c.l + b.r + 30.0
        if (abs(dx) > reach || abs(dz) > reach) return
        val Q = b.Q
        val e = b.he
        val low = b.C[1] - (abs(Q[3]) * e[0] + abs(Q[4]) * e[1] + abs(Q[5]) * e[2])
        if (low > c.dims[0] + c.hop + 8.0) return
        val sn = sin(c.yaw)
        val cs = kotlin.math.cos(c.yaw)
        val lx = dx * cs - dz * sn
        val lz = dx * sn + dz * cs
        val Wd = c.w + 2.0
        val F = c.front ?: c.l
        val B = c.back ?: -c.l
        val qx = IronYardMath.clip(lx, -Wd, Wd)
        val qz = IronYardMath.clip(lz, B, F)
        var nlx = lx - qx
        var nlz = lz - qz
        val d = hypot(nlx, nlz)
        val pen: Double
        if (d < 1e-6) {
            val px = Wd - abs(lx)
            val pf = F - lz
            val pb = lz - B
            if (px < pf && px < pb) {
                nlx = if (lx > 0) 1.0 else if (lx < 0) -1.0 else 1.0
                nlz = 0.0
                pen = px + b.r
            } else if (pf < pb) {
                nlx = 0.0
                nlz = 1.0
                pen = pf + b.r
            } else {
                nlx = 0.0
                nlz = -1.0
                pen = pb + b.r
            }
        } else {
            if (d >= b.r) return
            nlx /= d
            nlz /= d
            pen = b.r - d
        }
        val nx = nlx * cs + nlz * sn
        val nz = -nlx * sn + nlz * cs
        val px = c.x + qx * cs + qz * sn
        val pz = c.z - qx * sn + qz * cs
        val rx = px - c.x
        val rz = pz - c.z
        val mb = b.m
        val mc = c.m
        val heavy = mb > 0.3
        val k = mc / (mc + mb)
        b.C[0] += nx * pen * k
        b.C[2] += nz * pen * k
        c.x -= nx * pen * (1.0 - k)
        c.z -= nz * pen * (1.0 - k)
        val vcx = c.vx + c.turn * rz
        val vcz = c.vz - c.turn * rx
        val vn = (vcx - b.V[0]) * nx + (vcz - b.V[2]) * nz
        if (vn <= 0) return
        val I = 3.0 / (mc * (c.w * c.w + c.l * c.l))
        val A = rz * nx - rx * nz
        val j = vn * (if (heavy) 1.18 else 1.3) / (1.0 / mb + 1.0 / mc + I * A * A)
        wake(b)
        b.V[0] += nx * j / mb
        b.V[2] += nz * j / mb
        val tx = -nz
        val tz = nx
        val vt = (vcx - b.V[0]) * tx + (vcz - b.V[2]) * tz
        if (!heavy) {
            b.V[0] += tx * vt * 0.3
            b.V[2] += tz * vt * 0.3
            b.V[1] = max(b.V[1], min(260.0, vn * (if (b.kind == "bit") 0.32 else 0.22) + 20.0))
        }
        val spin = min(9.0, vn / (18.0 + b.r)) * (if (heavy) 0.25 else 1.0)
        b.W[0] += -nz * spin + (rng.next() - 0.5) * spin * 0.4
        b.W[2] += nx * spin + (rng.next() - 0.5) * spin * 0.4
        b.W[1] += (rng.next() - 0.5) * spin * 0.6
        c.vx -= nx * j / mc
        c.vz -= nz * j / mc
        c.turn = IronYardMath.clip(c.turn - I * A * j, -4.7, 4.7)
        if (b.kind == "bit") {
            if (c.i == sim.sel && vn > 180 && sim.time - lastClank > 0.09) {
                lastClank = sim.time
            }
            return
        }
        val p = b.ownerProp
        if (sim.state == IronYardSimulation.State.PLAYING) {
            // Structural car response scales with impulse per car mass (j/mc = hull delta-v).
            // Plastic cones and tiny 2-8 kg bits never dent steel (cosmetic kick only).
            // Solid drums/appliances/crates do deform panels and load suspension modestly,
            // with effective load scaled by sqrt(b.m / drumMass) so a full drum hits like a
            // ~150 kg steel barrel while a light tire stack barely bruises paint. Zone
            // cooldown inside sim.hit bounds multi-barrel pileups to lab cadence per 0.24s.
            if (heavy && vn > 140) {
                // Heavy concrete jersey barriers / dumpsters: closer to fixed-object wall
                // load (impulse weight 1.25 vs old 0.84), matching real ~45 km/h delta-v.
                sim.hit(c, nx, nz, px, pz, min(1250.0, .38 * vn + .66 * (j / mc) * 1.25), vt, vn)
            } else if (!heavy && b.m >= .02 && vn > 175.0) {
                val relMass = IronYardMath.clip(kotlin.math.sqrt(b.m / .11), .45, 1.0)
                val load = min(820.0, (.28 * vn + .66 * (j / mc) * 1.05) * relMass)
                sim.hit(c, nx, nz, px, pz, load, vt, vn)
            }
        } else if (heavy && vn > 140) {
            sim.hit(c, nx, nz, px, pz, min(1250.0, 0.34 * vn + 0.66 * j / mc * 0.84), vt, vn)
        }
        if (p != null && b.kind == "prop" && !p.broken) {
            // Volatile fuel/oil drums rupture on a solid hit instead of surviving multiple rams.
            val volatileMult = if (p.t.kind == "boom" || p.t.kind == "oil") 1.8 else 1.0
            p.hp -= max(0.0, vn - 60.0) * (0.55 + 0.45 * min(1.6, mc)) / 10.0 * volatileMult
            if (p.hp <= 0) breakProp(p, nx, nz, vn, c)
        }
    }

    private fun bodyHit(a: Body, b: Body) {
        val dx = b.C[0] - a.C[0]
        val dz = b.C[2] - a.C[2]
        val R = a.r + b.r
        if (abs(dx) > R || abs(dz) > R) return
        val d = hypot(dx, dz)
        if (d >= R || d < 1e-6 || abs(a.C[1] - b.C[1]) > a.he[1] + b.he[1] + 6.0) return
        val nx = dx / d
        val nz = dz / d
        val pen = R - d
        val ka = b.m / (a.m + b.m)
        a.C[0] -= nx * pen * ka
        a.C[2] -= nz * pen * ka
        b.C[0] += nx * pen * (1.0 - ka)
        b.C[2] += nz * pen * (1.0 - ka)
        b.dirty = true
        val vn = (a.V[0] - b.V[0]) * nx + (a.V[2] - b.V[2]) * nz
        if (vn <= 0) return
        val j = vn * 1.3 / (1.0 / a.m + 1.0 / b.m)
        a.V[0] -= nx * j / a.m
        a.V[2] -= nz * j / a.m
        b.V[0] += nx * j / b.m
        b.V[2] += nz * j / b.m
        wake(b)
        val p = if (b.kind == "prop") b.ownerProp else null
        if (p != null && !p.broken && vn > 120) {
            p.hp -= (vn - 120.0) * min(1.0, a.m / 0.05) / 12.0
            if (p.hp <= 0) breakProp(p, nx, nz, vn, null)
        }
    }

    fun breakProp(p: PropRuntime, nx: Double, nz: Double, vn: Double, src: IronYardCar?) {
        if (p.broken || p.pieces.size < 2) return
        p.broken = true
        val b = p.body ?: return
        val Q = b.Q
        val o = IronYardMath.app(Q, p.off)
        val G = doubleArrayOf(b.C[0] - o[0], b.C[1] - o[1], b.C[2] - o[2])
        val li = live.indexOf(b)
        if (li >= 0) live.removeAt(li)
        p.posX = 0.0; p.posY = 0.0; p.posZ = 0.0
        p.rotX = 0.0; p.rotY = 0.0; p.rotZ = 0.0
        p.moved = true
        val heavy = p.t.mass > 0.3
        val kick = if (heavy) 0.25 else 1.0
        for (q in p.pieces) {
            val Qq = IronYardMath.mul(Q, q.R0)
            val lp = IronYardMath.app(Q, q.p0[0], q.p0[1], q.p0[2])
            val cb = IronYardMath.app(Qq, q.bc)
            val C = doubleArrayOf(G[0] + lp[0] + cb[0], G[1] + lp[1] + cb[1], G[2] + lp[2] + cb[2])
            val pb = Body(
                "piece", sim.scene.objects[q.scenePiece.objectIndex], C,
                Q = Qq,
                he = q.he.copyOf(), off = q.bc.copyOf(),
                m = max(0.003, p.t.mass * 1.25 * q.vol / p.vol),
                ownerProp = p, ownerPiece = q,
            )
            val ox = C[0] - b.C[0]
            val oz = C[2] - b.C[2]
            val ol = hypot(ox, oz).let { if (it == 0.0) 1.0 else it }
            val sp = (40.0 + rng.next() * 110.0) * kick
            pb.V[0] = b.V[0] + ox / ol * sp + nx * vn * 0.3 * kick
            pb.V[1] = b.V[1] + (70.0 + rng.next() * 170.0) * kick + max(0.0, C[1] - b.C[1]) * 1.6
            pb.V[2] = b.V[2] + oz / ol * sp + nz * vn * 0.3 * kick
            pb.W[0] = (rng.next() - 0.5) * 11.0 * kick
            pb.W[1] = (rng.next() - 0.5) * 7.0 * kick
            pb.W[2] = (rng.next() - 0.5) * 11.0 * kick
            val hs = hypot(pb.V[0], pb.V[2])
            if (hs > 700) {
                pb.V[0] *= 700.0 / hs
                pb.V[2] *= 700.0 / hs
            }
            pb.V[1] = min(pb.V[1], 420.0)
            pb.awake = true
            pb.dirty = true
            q.body = pb
            q.moved = true
            live += pb
        }
        if (p.t.kind == "boom") queue += QueueEntry(sim.time + 0.05, b.C[0], b.C[2], src)
        if (p.t.kind == "oil") spill(b.C[0], b.C[2])
        if (src != null && sim.state == IronYardSimulation.State.PLAYING) {
            val boomy = p.t.kind == "boom"
            val pts = if (boomy) 60 else if (heavy) 45 else 25
            val n2 = if (boomy) 8 else 4
            src.score += pts
            src.nos = min(100.0, src.nos + n2)
            if (src.i == sim.sel) {
                sim.toast = (if (boomy) "ВЗРЫВ" else "РАЗГРОМ") + "  +$pts"
                sim.sub = (IronYardData.propName[p.type] ?: p.type) + "  /  N2O +$n2"
                sim.until = sim.time + 1.2
            }
        }
    }

    fun explode(x: Double, z: Double, src: IronYardCar?) {
        val k = blastN++ % 3
        blasts.removeAll { it.k == k }
        blasts += Blast(k, x, z, sim.time)
        if (!sim.dry) {
            sim.soundEvents += org.oncraft.render.api.RenderIronYardSound(
                kind = "explosion", x = x, y = 20.0, z = z, strength = 1.4,
            )
        }
        for (c in sim.cars) {
            if (!c.active) continue
            val dx = c.x - x
            val dz = c.z - z
            val d = hypot(dx, dz)
            if (d > 340) continue
            // Overpressure decay (power 1.7 instead of steep 2.4) reaches across ~3 car lengths.
            val falloff = 1.0 - d / 340.0
            val f = Math.pow(falloff, 1.7)
            val nx = dx / (if (d == 0.0) 1.0 else d)
            val nz = dz / (if (d == 0.0) 1.0 else d)
            c.vx += nx * f * 780.0 / c.m
            c.vz += nz * f * 780.0 / c.m
            c.up = max(c.up, f * 135.0)
            // Direction from car toward blast in car-local axes (identical to hit()'s dx/dz
            // projection with nxArg=-nx, nzArg=-nz so both torques reinforce).
            val cs = kotlin.math.cos(c.yaw)
            val sn = kotlin.math.sin(c.yaw)
            val dxL = -nx * cs + nz * sn
            val dzL = -nx * sn - nz * cs
            if (c.hp > 0) {
                c.rollV = IronYardMath.clip(c.rollV + dxL * f * 105.0, -130.0, 130.0)
                c.pitchV = IronYardMath.clip(c.pitchV - dzL * f * 70.0, -85.0, 85.0)
                c.turn += (rng.next() - 0.5) * 1.4 * f
            }
            // Dedicated short blast gate (0.22s) prevents triple-barrel instant deletion in one
            // frame while not being swallowed by the car's bumper-hit zone cooldown.
            if (f > 0.06 && c.hp > 0 && sim.time - c.lastBlastTime >= 0.22) {
                c.lastBlastTime = sim.time
                val pre = c.hp
                sim.hit(
                    c, -nx, -nz, c.x - nx * c.w, c.z - nz * c.w,
                    f * 1150.0, 0.0, f * 1150.0, ignoreZoneCooldown = true,
                )
                if (src != null && src !== c && sim.state == IronYardSimulation.State.PLAYING) {
                    if (c.hp < pre) { c.lastAttackerIdx = src.i; c.lastAttackTime = sim.time }
                    src.score += Math.round((pre - c.hp) * 7.0).toInt()
                    if (c.hp <= 0) {
                        src.score += 350
                        src.kos++
                    }
                }
            }
        }
        val all = ArrayList<Body>(live.size + bits.size)
        all += live
        all += bits
        for (b in all) {
            val dx = b.C[0] - x
            val dz = b.C[2] - z
            val d = hypot(dx, dz)
            if (d > 300) continue
            val f = 1.0 - d / 300.0
            val nx = dx / (if (d == 0.0) 1.0 else d)
            val nz = dz / (if (d == 0.0) 1.0 else d)
            val imp = min(460.0, f * 8.5 / max(b.m, 0.02))
            wake(b)
            b.V[0] += nx * imp
            b.V[2] += nz * imp
            val hs = hypot(b.V[0], b.V[2])
            if (hs > 650) {
                b.V[0] *= 650.0 / hs
                b.V[2] *= 650.0 / hs
            }
            b.V[1] = max(b.V[1], f * (if (b.m > 0.3) 55.0 else min(330.0, 150.0 + 2.0 / max(b.m, 0.01))))
            b.W[0] += (rng.next() - 0.5) * 14.0 * f
            b.W[2] += (rng.next() - 0.5) * 14.0 * f
            val p = if (b.kind == "prop") b.ownerProp else null
            if (p != null && !p.broken) {
                p.hp -= f * 190.0
                if (p.hp <= 0) breakProp(p, nx, nz, f * 700.0, src)
            }
        }
    }

    fun spill(x: Double, z: Double) {
        val k = oilN++ % 6
        slicks.removeAll { it.k == k }
        slicks += Slick(k, x, z, sim.time, 52.0 + rng.next() * 24.0)
    }

    /** Smooth oil film coverage (0..1) without hard edge step so local grip/yaw forces never chatter. */
    fun slickSmoothAt(x: Double, z: Double): Double {
        var best = 0.0
        for (o in slicks) {
            val rad = o.r * min(1.0, (sim.time - o.t0) / 1.6)
            if (rad <= 4.0) continue
            val d = hypot(x - o.x, z - o.z)
            if (d >= rad) continue
            val t = if (d <= rad * .62) 0.0 else (d - rad * .62) / (rad * .38)
            val cov = 1.0 - t * t * (3.0 - 2.0 * t)
            if (cov > best) best = cov
        }
        return best
    }

    fun slickAt(x: Double, z: Double): Double {
        for (o in slicks) {
            val r = o.r * min(1.0, (sim.time - o.t0) / 1.6)
            if (r > 4 && hypot(x - o.x, z - o.z) < r * 0.92) return 1.0
        }
        return 0.0
    }

    fun step(h: Double, act: List<IronYardCar>) {
        for (i in queue.indices.reversed()) {
            if (sim.time >= queue[i].t) {
                val e = queue.removeAt(i)
                explode(e.x, e.z, e.src)
            }
        }
        for (c in act) {
            var fr = -1e9
            var bk = 1e9
            val s = sin(c.yaw)
            val b = kotlin.math.cos(c.yaw)
            for (pt in c.hull) {
                val l = pt[0] * s + pt[1] * b
                fr = max(fr, l)
                bk = min(bk, l)
            }
            c.front = fr
            c.back = bk
        }
        for (b in live.toList()) if (b.awake) integrate(b, h)
        for (b in bits) if (b.awake) integrate(b, h)
        for (c in act) {
            var i = live.size - 1
            while (i >= 0) {
                val b = live.getOrNull(i)
                if (b != null) carHit(c, b)
                i--
            }
            for (b in bits) carHit(c, b)
        }
        for (a in live.toList()) {
            if (!a.awake) continue
            for (b in live.toList()) {
                if (a !== b) bodyHit(a, b)
            }
        }
        // Ring containment after car pushes: integrate() clamps before carHit(), which can
        // shove a heavy prop past the arena ring for one frame. Keep centers inside lim and
        // cancel outward normal velocity so pinned props press against barrier, not outside it.
        for (b in live) {
            val lim = 1136.0 - b.r
            val r = hypot(b.C[0], b.C[2])
            if (r > lim) {
                val nx = b.C[0] / r; val nz = b.C[2] / r
                b.C[0] = nx * lim; b.C[2] = nz * lim
                val vn = b.V[0] * nx + b.V[2] * nz
                if (vn > 0.0) { b.V[0] -= vn * nx; b.V[2] -= vn * nz }
                b.dirty = true
            }
        }
    }

    fun draw() {
        for (b in live) {
            if (!b.dirty) continue
            b.dirty = false
            val o = IronYardMath.app(b.Q, b.off)
            val e = IronYardMath.toE(b.Q)
            b.posX = b.C[0] - o[0]
            b.posY = b.C[1] - o[1]
            b.posZ = b.C[2] - o[2]
            b.rotX = e[0]; b.rotY = e[1]; b.rotZ = e[2]
            val owner = b.ownerProp
            if (b.kind == "prop" && owner != null) {
                owner.moved = true
                owner.posX = b.posX; owner.posY = b.posY; owner.posZ = b.posZ
                owner.rotX = e[0]; owner.rotY = e[1]; owner.rotZ = e[2]
            }
            // Pieces keep their latest pose in Body itself.
        }
        for (b in bits) {
            if (!b.dirty) continue
            b.dirty = false
            val f = b.ownerFam ?: continue
            val Q = b.Q
            val ids = b.ids ?: continue
            val offs = b.offs ?: continue
            f.dirty = true
            for (j in ids.indices) {
                val i = ids[j] * 3
                val x = offs[j * 3].toDouble()
                val y = offs[j * 3 + 1].toDouble()
                val z = offs[j * 3 + 2].toDouble()
                f.v[i] = (b.C[0] + Q[0] * x + Q[1] * y + Q[2] * z).toFloat()
                f.v[i + 1] = (b.C[1] + Q[3] * x + Q[4] * y + Q[5] * z).toFloat()
                f.v[i + 2] = (b.C[2] + Q[6] * x + Q[7] * y + Q[8] * z).toFloat()
                val nb = f.nb
                val nv = f.nv
                if (nb != null && nv != null) {
                    val a = nb[i]
                    val c = nb[i + 1]
                    val d = nb[i + 2]
                    nv[i] = (Q[0] * a + Q[1] * c + Q[2] * d).toFloat()
                    nv[i + 1] = (Q[3] * a + Q[4] * c + Q[5] * d).toFloat()
                    nv[i + 2] = (Q[6] * a + Q[7] * c + Q[8] * d).toFloat()
                }
            }
        }
        for (f in fams) if (f.dirty) {
            f.dirty = false
            f.changed = true
            f.uploadDirty = true
        }
        for (e in blasts) {
            val u = sim.time - e.t0
            val fire = fxPool["Fire"]?.getOrNull(e.k)
            val smoke = fxPool["Smoke"]?.getOrNull(e.k)
            val scorch = fxPool["Scorch"]?.getOrNull(e.k)
            if (fire != null && !e.fireDone) {
                if (u < 0.95) {
                    val r = 16.0 + 108.0 * (1.0 - exp(-u * 7.5))
                    fxState[fire.index]?.apply {
                        visible = true; x = e.x; y = -r * 0.25 + u * 55.0; z = e.z
                        sx = r; sy = r * 0.8; sz = r; alpha = max(0.0, 95.0 * (1.0 - u / 0.95))
                    }
                } else {
                    e.fireDone = true
                    fxState[fire.index]?.visible = false
                }
            }
            if (smoke != null && !e.smokeDone) {
                val v = u - 0.1
                if (v > 0 && v < 2.6) {
                    val r = 26.0 + 120.0 * (1.0 - exp(-v * 1.6))
                    fxState[smoke.index]?.apply {
                        visible = true; x = e.x + v * 14.0; y = v * 85.0; z = e.z
                        sx = r; sy = r * 0.85; sz = r; alpha = max(0.0, 70.0 * (1.0 - v / 2.6))
                    }
                } else if (v >= 2.6) {
                    e.smokeDone = true
                    fxState[smoke.index]?.visible = false
                }
            }
            if (scorch != null && !e.scorchDone) {
                e.scorchDone = true
                fxState[scorch.index]?.apply {
                    visible = true; x = e.x; y = 0.55 + 0.06 * e.k; z = e.z
                    sx = 85.0; sy = 1.0; sz = 85.0; ry = rng.next() * 360.0
                }
            }
        }
        for (o in slicks) {
            val obj = fxPool["Oil"]?.getOrNull(o.k) ?: continue
            if (o.done) continue
            val u = min(1.0, (sim.time - o.t0) / 1.6)
            val r = max(1.0, o.r * (1.0 - (1.0 - u) * (1.0 - u)))
            fxState[obj.index]?.apply {
                visible = true; x = o.x; y = 0.86 + 0.05 * o.k; z = o.z
                sx = r; sy = 1.0; sz = r
            }
            if (u >= 1) o.done = true
        }
    }
}
