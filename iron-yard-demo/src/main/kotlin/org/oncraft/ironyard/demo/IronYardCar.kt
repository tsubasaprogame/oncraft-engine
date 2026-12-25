package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.sqrt

/** Deterministic RNG used everywhere the original script called `Math.random()`. */
class IronYardRng(seed: Long) {
    private var state: Long = if (seed == 0L) 0x9E3779B97F4A7C15UL.toLong() else seed

    fun next(): Double {
        var z = state
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        state += 0x9E3779B97F4A7C15UL.toLong()
        val mixed = z xor (z ushr 31)
        return (mixed ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    fun range(lo: Double, hi: Double): Double = lo + (hi - lo) * next()
}

/** One deformable mesh instance: vertex array mutated by impacts (`bendKit`, `hit`). */
class DeformMesh(
    val base: FloatArray,
    vertices: FloatArray,
    val indices: IntArray?,
    val baseNormals: FloatArray?,
    normals: FloatArray?,
) {
    var v: FloatArray = vertices
    var n: FloatArray? = normals
    var dented: Boolean = false
    var uv: FloatArray? = null
    var changed: Boolean = false
}

/** Runtime part of a car: stock scene part or a procedurally built tuning part. */
class CarPart(
    val key: String,
    val objectIndex: Int,
    var px: Double,
    var py: Double,
    var pz: Double,
    var rx: Double = 0.0,
    var ry: Double = 0.0,
    var rz: Double = 0.0,
) {
    val built: MutableList<Pair<String, DeformMesh>> = ArrayList()
    val children: MutableList<SceneObject> = ArrayList()
    var mesh: DeformMesh? = null
    val skins: MutableList<DeformMesh> = ArrayList()
    var off: Boolean = false
    var free: Boolean = false
    var changed: Boolean = false
    var hinge: Hinge? = null
    var bend: Bend? = null
    var shift: Shift? = null
    var mount: DoubleArray? = null // [L, R]
    var lastPose: DoubleArray? = null
    var restX: Double = px
    var restY: Double = py
    var restZ: Double = pz

    data class Hinge(var a: Double = 0.0, var v: Double = 0.0, var goal: Double = 0.0, var side: Double = 0.0)
    class Bend(var src: FloatArray, var shown: FloatArray, var start: Double, var duration: Double)
    class Shift(var x: Double = 0.0, var y: Double = 0.0, var z: Double = 0.0, var twist: Double = 0.0)
}

class IronYardSetup(
    var F: Double, var B: Double, var side: Double, var wing: Double, var motor: Double,
    var spring: Double, var gear: Double, var nitro: Double, var tire: Double,
    var thrust: Double, var grip: Double, var drain: Double, var boost: Double,
)

/**
 * A derby car: physical parameters, tuning config and parts. Mirrors the
 * original script's per-car object (without transient driving state, which
 * lives in [IronYardCarState]).
 */
class IronYardCar(val i: Int, val sceneCar: SceneCar) {
    val baseW: Double = IronYardData.params[i][0]
    val baseL: Double = IronYardData.params[i][1]
    val baseR: Double = IronYardData.params[i][2]
    val baseMass: Double = IronYardData.params[i][3]
    val basePower: Double = IronYardData.params[i][4]
    val dims: IntArray = IronYardData.dims[i]

    var w: Double = baseW
    var l: Double = baseL
    var r: Double = baseR
    var m: Double = baseMass
    var fullMass: Double = baseMass
    var power: Double = basePower
    var setup: IronYardSetup = IronYardSetup(
        0.32, 0.32, 0.0, if (i == 0 || i == 1) 0.0 else 0.0, 0.0,
        0.5, 0.5, 0.5, 0.5, 1.0, 1.0, 32.0, 1.64,
    )

    val cfg: IntArray = IntArray(IronYardData.cat.size) { -1 }
    val custom: MutableMap<Int, String> = HashMap()
    val parts: LinkedHashMap<String, CarPart> = LinkedHashMap()
    val live: Array<MutableList<CarPart>> = Array(IronYardData.cat.size) { ArrayList() }

    // ---- Transient simulation state (reset by IronYardSimulation.reset) ----
    var active: Boolean = true
    var x: Double = 0.0
    var z: Double = 0.0
    var yaw: Double = 0.0
    @JvmField
    var X: Double = 0.0
    @JvmField
    var Z: Double = 0.0
    @JvmField
    var A: Double = 0.0
    var vx: Double = 0.0
    var vz: Double = 0.0
    var turn: Double = 0.0
    var steering: Double = 0.0
    var rollV: Double = 0.0
    var pitchV: Double = 0.0
    var roll: Double = 0.0
    var pitch: Double = 0.0
    var hop: Double = 0.0
    var up: Double = 0.0
    var spin: Double = 0.0
    var engine: Double = 0.0
    var heat: Double = 0.35
    var brakeHeat: Double = 0.0
    var landRecover: Double = -1.0
    var landShock: Double = 0.0
    var tankIntegrity: Double = 1.0
    var tankFuel: Double = 1.0
    var lastAc: Double = 0.0
    var lastAttackerIdx: Int = -1
    var lastAttackTime: Double = -100.0
    var pinScoreTime: Double = -10.0
    var broken: String? = null
    var crush: MutableMap<String, Double> = HashMap()
    var tires: MutableMap<String, Double> = HashMap()
    var susp: MutableMap<String, Double> = HashMap()
    var damage: MutableMap<String, Double> = HashMap()
    var strain: MutableMap<String, Double> = HashMap()
    var last: MutableMap<String, Double> = HashMap()
    var paid: MutableMap<Int, Double> = HashMap()
    var hp: Double = 100.0
    var loss: Int = 0
    var score: Int = 0
    var kos: Int = 0
    var chain: Int = 0
    var chainTime: Double = -10.0
    var nos: Double = 55.0
    var boost: Boolean = false
    var rearm: Double = 0.0
    var skid: Boolean = false
    var braking: Boolean = false
    var reversing: Boolean = false
    var load: Double = 0.0
    var lastHit: String = ""
    var lastTime: Double = -10.0
    var target: IronYardCar? = null
    var seek: Double = 0.0
    var cool: Double = 0.0
    var evadeX: Double = 0.0
    var evadeZ: Double = 0.0
    var lastBlastTime: Double = -10.0
    var lastShockTime: Double = -10.0
    var reverse: Double = 0.0
    var stuck: Double = 0.0
    var front: Double? = null
    var back: Double? = null
    var prevT: DoubleArray? = null
    var jetObject: SceneObject? = null
    var lit: Boolean = false
    var shards: Shards? = null
    var spark: Spark? = null
    var sink: Double = 0.0
    var hull: List<DoubleArray> = emptyList()

    class Shards(var x: Double, var y: Double, var z: Double, var t: Double, var vx: Double, var vz: Double)
    class Spark(
        var x: Double, var z: Double, var t: Double, var f: Double,
        var nx: Double = 0.0, var nz: Double = 1.0, var slide: Double = 0.0,
        var graze: Boolean = false, var low: Boolean = false,
    )

    init {
        for ((key, sp) in sceneCar.parts) {
            val part = CarPart(key, sp.objectIndex, sp.px, sp.py, sp.pz, sp.rx, sp.ry, sp.rz)
            part.children += sp.children
            if (deformableKey(key)) {
                val obj = IronYardScene.shared.objects[sp.objectIndex]
                val g = IronYardScene.shared.geometryFor(obj)
                if (g != null) {
                    part.mesh = DeformMesh(
                        g.positions.copyOf(), g.positions.copyOf(), g.indices.copyOf(),
                        g.normals.copyOf(), g.normals.copyOf(),
                    )
                }
            }
            parts[key] = part
        }
        spec(this)
    }

    fun spec() = spec(this)

    /** Color hex for a painted scene part, or null when the stock material is kept. */
    fun paintColor(partKey: String): String? {
        if (Regex("^(hood|roof|deck|quarter|door|fender)").containsMatchIn(partKey)) {
            val id = when {
                partKey == "roof" && cfg[13] != -1 -> 13
                partKey == "hood" && cfg[14] != -1 -> 14
                else -> 0
            }
            val n = cfg[id]
            val white = i == 6 && partKey == "roof"
            return when {
                n < 0 -> if (white) "#f4efe2" else IronYardData.native[i]
                n == 10 -> custom[id] ?: IronYardData.colors[0]
                else -> IronYardData.colors[n]
            }
        }
        if (Regex("^(wind|rear|port)").containsMatchIn(partKey)) {
            val n = cfg[12]
            return if (n < 0) "#182a36" else glassColors[n]
        }
        return null
    }

    fun paintAlpha(partKey: String): Int {
        if (Regex("^(hood|roof|deck|quarter|door|fender)").containsMatchIn(partKey)) {
            val id = when {
                partKey == "roof" && cfg[13] != -1 -> 13
                partKey == "hood" && cfg[14] != -1 -> 14
                else -> 0
            }
            val n = cfg[id]
            return if (n < 0) 100 else if (partKey.startsWith("door")) 83 else 12
        }
        if (Regex("^(wind|rear|port)").containsMatchIn(partKey)) {
            val n = cfg[12]
            return if (n < 0) 92 else 72 + n * 2
        }
        return 100
    }

    companion object {
        val glassColors = listOf(
            "#572e32", "#614b2c", "#65727c", "#101318", "#153555",
            "#154542", "#35442a", "#392747", "#4f283d", "#344453",
        )

        fun deformableKey(key: String): Boolean =
            Regex("^(hood|deck|roof|fender|quarter|door|valance|frame)").containsMatchIn(key)

        /** CG height / track width roll propensity normalized to reference stock type 7 (~1.0). */
        fun cgTrackFactor(c: IronYardCar): Double {
            val hCg = c.r * .55 + c.dims[1] * .45
            return IronYardMath.clip((hCg / kotlin.math.max(30.0, c.w)) / (40.5 / 47.0), .8, 1.35)
        }

        /** Direct port of `spec(c)`. */
        fun spec(c: IronYardCar) {
            val valOf: (Int, Double) -> Double = { idx, fallback -> if (c.cfg[idx] < 0) fallback else c.cfg[idx] / 9.0 }
            val F = valOf(1, 0.32)
            val B = valOf(2, 0.32)
            val side = valOf(10, 0.0)
            val wing = valOf(7, if (c.parts["spoiler"] != null) 0.35 else 0.0)
            val motor = valOf(6, 0.0)
            val spring = valOf(15, 0.5)
            val gear = valOf(16, 0.5)
            val nitro = valOf(17, 0.5)
            val tire = valOf(18, 0.5)
            c.m = c.baseMass + 0.05 * (tire - 0.5) + 0.052 * (F + B - 0.64) + 0.037 * side + 0.014 * motor
            c.fullMass = c.m
            c.power = c.basePower * (1.0 + motor * 0.092 + (gear - 0.5) * 0.2 - 0.032 * wing)
            c.setup = IronYardSetup(
                F = F, B = B, side = side, wing = wing, motor = motor, spring = spring,
                gear = gear, nitro = nitro, tire = tire,
                thrust = (1.22 - 0.44 * gear) * (1.04 - 0.08 * tire) * sqrt(c.baseMass / c.m),
                grip = 0.78 + 0.44 * spring,
                drain = 22.0 + nitro * 20.0,
                boost = 1.43 + 0.42 * nitro,
            )
        }

        fun hexToRgb(hex: String): Triple<Float, Float, Float> {
            val s = hex.removePrefix("#")
            val v = s.toInt(16)
            return Triple(
                ((v shr 16) and 0xff) / 255f,
                ((v shr 8) and 0xff) / 255f,
                (v and 0xff) / 255f,
            )
        }

        /** Wheel axle z as used by the original script (front-left wheel mount). */
        fun axle(c: IronYardCar): Double = c.parts["wheelFL"]?.pz ?: (c.l + 8.0)
    }
}

/** Unused helper kept internal to avoid accidental kotlin.math import drift in callers. */
internal fun hypot2(x: Double, z: Double): Double = sqrt(x * x + z * z)

@Suppress("unused")
private fun absDouble(v: Double): Double = abs(v)
