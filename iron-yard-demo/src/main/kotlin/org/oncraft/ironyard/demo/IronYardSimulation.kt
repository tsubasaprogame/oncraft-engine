package org.oncraft.ironyard.demo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.sign
import java.util.Locale

/**
 * Deterministic port of the IRON YARD • Derby Six simulation: menu/shop
 * tuning, 120 Hz crash physics, collisions, damage, series scoring and the
 * built-in QA benches (`bench`, `matrix`).
 */
class IronYardSimulation(seed: Long = 0x1A2B3C4D5E6F7788L) {
    enum class State { MENU, PLAYING, PAUSED, OVER }
    enum class Mode { NONE, SHOP, TEST, INSPECT }

    class Overlap(val best: Double, val nx: Double, val nz: Double, val px: Double, val pz: Double)

    class Pulse(
        val t: Double, val amp: Double, val nx: Double, val nz: Double,
        val dx: Double, val dz: Double, val graze: Boolean,
    )

    class FailRow(val car: Int, val angle: Int, val zone: String, val hp: Double)

    /** One fraction bar of the garage stat panel (`#setup`). */
    class SpecBar(val label: String, val fraction: Double, val value: String)

    /** One button of the garage option grid (`#options`). */
    class ShopOption(
        val index: Int,
        val label: String,
        val swatch: String?,
        val chosen: Boolean,
    )

    /** One damage tile of the crash lab (`#zones`). */
    class LabZone(
        val key: String,
        val label: String,
        val damage: Double,
        val text: String,
    )

    /** One tire chip of the crash lab (`#rubber`). */
    class TireChip(
        val key: String,
        val label: String,
        val pressure: Double,
        val text: String,
        val flat: Boolean,
    )

    /** One standings row (`table(rows)` / result board). */
    class BoardRow(
        val place: Int,
        val car: Int,
        val name: String,
        val hp: Double,
        val wrecked: Boolean,
        val score: Int,
        val total: Double,
        val player: Boolean,
    )

    /** Parsed discrete UI action; `ironYardAction` is `verb[:arg[:arg]]`. */
    class ParsedAction(val verb: String, val args: List<String>, val number: Double? = null)

    val scene: IronYardScene = IronYardScene.shared
    val cars: List<IronYardCar> = List(9) { IronYardCar(it, scene.cars[it]) }
    val rng = IronYardRng(seed)

    var sel: Int = 7
    var state: State = State.MENU
        private set
    var mode: Mode = Mode.NONE
    var heat: Int = 1
    var ready: Double = 0.0

    var time: Double = 0.0
    var clock: Double = 0.0
    var acc: Double = 0.0
    var shake: Double = 0.0
    var hud: Double = 0.0
    var count: Int = 0
    var round: Int = 0
    var testV: Double = 625.0
    var peak: Double = 0.0
    var lastZone: String = ""
    var labPass: Int = 0
    var dry: Boolean = false
    var reduced: Boolean = false
    var busy: Boolean = false

    var velocityKmh: Int = 45
    var angleTestIndex: Int = 0
    var catID: Int = 0
    var angle: Double = 0.74
    var goal: Double = 0.74
    var cx: Double = 0.0
    var cz: Double = 0.0

    var toast: String = ""
    var sub: String = ""
    var until: Double = 0.0
    var boostPull: Double = 0.0
    var finalized: Boolean = false
    var impactTime: Double = -1.0
    var impactPoint: DoubleArray? = null
    var pulse: Pulse? = null
    var slow: Double = 0.0
    var muted: Boolean = false
    var recoil: Boolean = true
    var labVisible: Boolean = false
    var labInfo: String = ""
    var labText: String = ""
    var labZones: List<LabZone> = emptyList()
    var rubber: List<TireChip> = emptyList()
    var strikeEnabled: Boolean = true
    var boardRows: List<BoardRow> = emptyList()
    /** Brake-trail quads, 240 slots x 12 floats, exactly like the JS `marks`. */
    /** Sound events emitted by physics between presentation snapshots (sim thread only). */
    val soundEvents: MutableList<org.oncraft.render.api.RenderIronYardSound> = ArrayList()

    /** Drains up to [MAX_SOUND_EVENTS] oldest events deterministically. */
    fun drainSoundEvents(): List<org.oncraft.render.api.RenderIronYardSound> {
        if (soundEvents.isEmpty()) return emptyList()
        // Bound stale backlog under extreme simultaneous pile-ups (keep newest).
        if (soundEvents.size > MAX_SOUND_BACKLOG) {
            soundEvents.subList(0, soundEvents.size - MAX_SOUND_BACKLOG).clear()
        }
        val count = minOf(soundEvents.size, MAX_SOUND_EVENTS)
        val out = soundEvents.subList(0, count).toList()
        // Remove only what was emitted; overflow beyond MAX_SOUND_EVENTS stays for
        // the next snapshot instead of being dropped by a full clear().
        soundEvents.subList(0, count).clear()
        return out
    }

    val marks: FloatArray = FloatArray(MARK_SLOTS * 12)
    /**
     * True when [marks] changed since the last presentation snapshot; the
     * snapshot consumes the flag. `reset` raises it so the client re-clears
     * the whole buffer after a zero fill.
     */
    var marksDirty: Boolean = false
    var markCursor: Int = 0
    var nextMark: Double = 0.0
    var damageText: String = ""
    var statusText: String = ""
    var specText: String = ""
    var hintText: String = ""
    var messageText: String = ""
    var summaryText: String = ""
    var noteText: String = ""
    var boardText: String = ""
    var testButtonText: String = "Краш-тест"
    var againText: String = "Ещё раз"
    var specBars: List<SpecBar> = emptyList()
        private set
    var presetActive: BooleanArray = BooleanArray(IronYardData.presets.size)
        private set
    var optionIndexText: String = ""
        private set
    var paintVisible: Boolean = false
        private set
    var paintValue: String = "#000000"
        private set
    var shopOptions: List<ShopOption> = emptyList()
        private set

    val totals: DoubleArray = DoubleArray(9)
    val keys: MutableSet<String> = HashSet()
    val props: IronYardProps = IronYardProps(this)

    init {
        garage()
    }

    // ---------------------------------------------------------------- helpers

    fun held(a: String, b: String): Boolean = keys.contains(a) || keys.contains(b)

    fun fmt(c: IronYardCar): String = IronYardData.names[c.i].substring(3)

    fun axle(c: IronYardCar): Double = c.parts["wheelFL"]?.pz ?: (c.l + 8.0)

    fun ranked(live: Boolean = true): List<IronYardCar> = cars.sortedWith { a, b ->
        // d = points(b) - points(a): when b has more points, b must come BEFORE a (return +1).
        val d = (totals[b.i] - totals[a.i]) + if (live) (b.score - a.score).toDouble() else 0.0
        if (d > 0) 1 else if (d < 0) -1 else {
            val h = b.hp - a.hp
            if (h > 0) 1 else if (h < 0) -1 else a.i - b.i
        }
    }

    // ------------------------------------------------------------ state setters

    fun setState(st: State) {
        state = st
        keys.clear()
        againText = if (st == State.PAUSED) "Продолжить" else "Ещё раз"
    }

    fun garage() {
        mode = Mode.SHOP
        reset(true)
        testButtonText = "Краш-тест"
        statusText = "#" + IronYardData.numbers[sel] + "  /  " + IronYardData.names[sel].substring(3)
        showOptions()
        view(0.1)
    }

    fun selectCar(index: Int) {
        sel = index
        garage()
    }

    fun setCategory(id: Int) {
        catID = id
        goal = IronYardData.categoryAngles[id] / IronYardMath.DEG
        showOptions()
    }

    fun turnCamera(degrees: Double) {
        goal = degrees / IronYardMath.DEG
    }

    private fun view(dt: Double) {
        angle += IronYardMath.wrap(goal - angle) * (1 - exp(-10 * dt))
    }

    fun showOptions() {
        showSpec()
        val c = cars[sel]
        val n = c.cfg[catID]
        val col = catID == 0 || catID in 12..14
        optionIndexText = when {
            n < 0 -> "СТОК"
            n == 10 -> "RGB"
            else -> (n + 1).toString().padStart(2, '0') + " / 10"
        }
        paintVisible = catID == 0 || catID == 13 || catID == 14
        paintValue = c.custom[catID] ?: IronYardData.colors.getOrNull(n) ?: IronYardData.native[sel]
        shopOptions = List(10) { i ->
            val text = if (col) IronYardData.labels[i] else {
                val suffix = when (catID) {
                    15 -> IronYardData.optionLabels15[i]
                    16 -> IronYardData.optionLabels16[i]
                    17 -> String.format(Locale.ROOT, "%.1f сек", 100.0 / (22.0 + i * 20.0 / 9.0))
                    18 -> IronYardData.optionLabels18[i]
                    else -> IronYardData.series[i]
                }
                (i + 1).toString().padStart(2, '0') + "  " + suffix
            }
            ShopOption(
                index = i,
                label = text,
                swatch = if (col) IronYardData.colors[i] else null,
                chosen = i == n,
            )
        }
    }

    fun showSpec() {
        val c = cars[sel]
        c.spec()
        val s = c.setup
        specText = IronYardData.types[sel] + "  /  " + Math.round(c.m * 1500) + " кг  /  " +
            Math.round(c.power * .072) + " км/ч  /  N2O " +
            String.format(Locale.ROOT, "%.1f", 100.0 / s.drain) + " с"
        hintText = IronYardData.tips[catID] ?: "Выбери вариант и поверни машину для осмотра."
        val gripWing = s.grip + .17 * s.wing
        val armor = .28 + .34 * s.F + .23 * s.B + .15 * s.side
        specBars = listOf(
            SpecBar("Разгон", IronYardMath.clip(s.thrust * c.power / 1300.0 * 100.0, 0.0, 100.0) / 100.0, Math.round(s.thrust * c.power / 10).toString()),
            SpecBar("Сцепление", IronYardMath.clip(gripWing / 1.4 * 100.0, 0.0, 100.0) / 100.0, Math.round(gripWing * 100).toString()),
            SpecBar("Защита", IronYardMath.clip(armor * 100.0, 0.0, 100.0) / 100.0, Math.round(28 + 34 * s.F + 23 * s.B + 15 * s.side).toString()),
            SpecBar("Нитро", IronYardMath.clip(s.boost / 1.85 * 100.0, 0.0, 100.0) / 100.0, "x" + String.format(Locale.ROOT, "%.2f", s.boost)),
        )
        presetActive = BooleanArray(IronYardData.presets.size) { p ->
            val preset = IronYardData.presets[p]
            preset.indices.all { i -> preset[i] == c.cfg[i] }
        }
    }

    // --------------------------------------------------------------- shop tuning

    fun tune(list: List<Pair<Int, Int>>) {
        if (busy || mode != Mode.SHOP || state != State.MENU) return
        busy = true
        noteText = "Монтаж..."
        try {
            val c = cars[sel]
            for ((id, n) in list) {
                if (c.cfg[id] != n || n == 10) fit(c, id, n)
            }
            noteText = "Установлено · потяни для обзора"
        } finally {
            busy = false
            showOptions()
        }
    }

    fun setColor(hex: String) {
        cars[sel].custom[catID] = hex
        tune(listOf(catID to 10))
    }

    fun factoryReset() {
        tune(IronYardData.cat.indices.map { it to -1 })
    }

    fun shuffle() {
        tune(IronYardData.cat.indices.map { it to (rng.next() * 10).let { v -> min(9, v.toInt()) } })
    }

    fun fit(c: IronYardCar, id: Int, n: Int) {
        if (id >= 15) {
            c.cfg[id] = n
            c.spec()
            return
        }
        if (id == 0 || id >= 12) {
            c.cfg[id] = n
            c.spec()
            return
        }
        val mods = ArrayList<CarPart>()
        val deform = id in DEFORM_KINDS
        if (n >= 0) {
            for (b in IronYardBuild.build(c.i, c.w, c.l, c.r, c.dims, id, n)) {
                val part = CarPart("mod_" + b.key, -1, b.x, b.y, b.z)
                for ((material, ms) in b.meshes) {
                    val dm = DeformMesh(ms.vertices.copyOf(), ms.vertices.copyOf(), ms.indices.copyOf(), null, null)
                    part.built += material to dm
                    if (deform) part.skins += dm
                }
                mods += part
            }
        }
        for (p in c.live[id]) c.parts.remove(p.key)
        for (key in IronYardData.CATS[id]) {
            val p = c.parts[key]
            if (p != null) p.off = n >= 0
        }
        for (p in mods) c.parts[p.key] = p
        c.live[id] = mods
        c.cfg[id] = n
        c.spec()
    }

    // ------------------------------------------------------------------- reset

    fun reset(demo: Boolean, keep: Boolean = false) {
        props.resetProps(demo)
        // JS reset clears loose debris unconditionally, even when dry: QA suites
        // (bench/matrix) reuse the simulation across scenarios without resetting props.
        props.loose.clear()
        if (!dry) {
            soundEvents.clear()
            marks.fill(0f)
            markCursor = 0
            nextMark = 0.0
            // Flag the zeroed buffer so the client clears its BrakeTrails slots.
            marksDirty = true
        }
        pulse = null
        slow = 0.0
        ready = if (demo) 0.0 else 3.0
        boostPull = 0.0
        finalized = false
        until = 0.0
        hud = 1.0
        round = if (keep) round + 1 else 1
        testV = velocityKmh / 0.072
        peak = 0.0
        lastZone = ""
        impactTime = -1.0
        impactPoint = null
        labVisible = false
        labInfo = ""
        labText = ""
        labZones = emptyList()
        rubber = emptyList()
        strikeEnabled = true
        boardRows = emptyList()
        boardText = ""
        damageText = ""
        time = 0.0
        acc = 0.0
        shake = 0.0
        count = 0

        setState(if (demo) State.MENU else State.PLAYING)

        val player = cars[sel]
        specText = IronYardData.types[sel] + "   /   " + Math.round(player.m * 1500) + " кг   /   " +
            Math.round(player.power * .072) + " км/ч"
        statusText = "ИСПЫТАНИЕ  /  " + IronYardData.labelsHit.getOrElse(angleTestIndex) { IronYardData.labelsHit[0] }

        for (c in cars) {
            val player = cars[sel]
            val carried: Array<Any?>? = if (keep && c === player) {
                arrayOf(
                    c.hp, c.loss, c.susp, c.damage, c.strain, c.engine, c.broken, c.crush, c.tires,
                )
            } else null

            var a = ((c.i - sel + 9) % 9) * 2 * PI / 9
            var x = 805 * sin(a)
            var z = 805 * cos(a)
            var yaw = a + PI
            var active = true

            if (demo && mode == Mode.SHOP) {
                active = c === player
                x = 0.0; z = 0.0; yaw = 0.0
            } else if (demo) {
                active = c === player || c.i == (sel + 1) % 9
                val dir = if (angleTestIndex % 2 != 0) -1.0 else 1.0
                val ax = axle(player)
                val me = c === player
                val rival = cars[(sel + 1) % 9]
                val dist0 = (player.l + rival.l + 14 + testV * .53) / 2
                val dist1 = player.l + rival.l + 14 + testV * .53
                val distS = player.w + rival.l + 9 + testV * .53
                val pos: DoubleArray = when {
                    angleTestIndex == 0 -> if (me) doubleArrayOf(-dist0, 0.0, PI / 2) else doubleArrayOf(dist0, 0.0, -PI / 2)
                    angleTestIndex == 1 -> if (me) doubleArrayOf(0.0, 0.0, PI / 2) else doubleArrayOf(-dist1, 0.0, PI / 2)
                    angleTestIndex == 8 -> if (me) doubleArrayOf(0.0, 0.0, 0.0) else doubleArrayOf(
                        player.w + c.w + (.53 * testV) * sin(.19) + 4,
                        player.l + c.l + (.53 * testV) * cos(.19),
                        PI + .19,
                    )
                    me -> doubleArrayOf(0.0, 0.0, 0.0)
                    else -> doubleArrayOf(
                        dir * distS,
                        if (angleTestIndex < 4) 0.0 else ax * (if (angleTestIndex < 6) 1.0 else -1.0),
                        -dir * PI / 2,
                    )
                }
                x = pos[0]; z = pos[1]; yaw = pos[2]
            }

            c.active = active
            c.x = x; c.z = z; c.yaw = yaw
            c.X = x; c.Z = z; c.A = yaw
            c.vx = if (demo && mode != Mode.SHOP) sin(yaw) * (if (angleTestIndex == 0) testV * .5 else if (c === player) 0.0 else testV) else 0.0
            c.vz = if (demo && mode != Mode.SHOP) cos(yaw) * (if (angleTestIndex == 0) testV * .5 else if (c === player) 0.0 else testV) else 0.0
            c.broken = null
            c.crush = hashMapOf("F" to 0.0, "B" to 0.0, "FL" to 0.0, "FR" to 0.0, "BL" to 0.0, "BR" to 0.0)
            c.tires = hashMapOf("FL" to 1.0, "FR" to 1.0, "BL" to 1.0, "BR" to 1.0)
            c.last = HashMap()
            c.strain = HashMap()
            c.engine = 0.0
            c.heat = 0.35
            c.brakeHeat = 0.0
            c.landRecover = -1.0
            c.landShock = 0.0
            c.tankIntegrity = 1.0
            c.tankFuel = 1.0
            c.lastAc = 0.0
            c.lastAttackerIdx = -1
            c.lastAttackTime = -100.0
            c.pinScoreTime = -10.0
            c.susp = hashMapOf("FL" to 0.0, "FR" to 0.0, "BL" to 0.0, "BR" to 0.0)
            c.pitch = 0.0; c.pitchV = 0.0; c.rollV = 0.0; c.roll = 0.0
            c.hop = 0.0; c.up = 0.0; c.steering = 0.0; c.prevT = null; c.load = 0.0; c.skid = false
            c.braking = false; c.reversing = false
            c.sink = 0.0
            c.lastHit = ""; c.lastTime = -10.0; c.spin = 0.0; c.turn = 0.0; c.hp = 100.0
            c.cool = 0.0; c.evadeX = 0.0; c.evadeZ = 0.0; c.lastBlastTime = -10.0; c.lastShockTime = -10.0; c.reverse = 0.0; c.stuck = 0.0
            c.score = 0; c.kos = 0; c.chain = 0; c.chainTime = -10.0
            c.paid = HashMap()
            c.nos = 55.0; c.boost = false; c.rearm = 0.0; c.loss = 0
            c.damage = HashMap()
            c.target = null; c.seek = 0.0
            c.front = null; c.back = null
            c.jetObject = null; c.lit = false; c.shards = null; c.spark = null
            if (carried != null) {
                c.hp = carried[0] as Double
                c.loss = carried[1] as Int
                @Suppress("UNCHECKED_CAST")
                c.susp = carried[2] as MutableMap<String, Double>
                @Suppress("UNCHECKED_CAST")
                c.damage = carried[3] as MutableMap<String, Double>
                @Suppress("UNCHECKED_CAST")
                c.strain = carried[4] as MutableMap<String, Double>
                c.engine = carried[5] as Double
                c.broken = carried[6] as String?
                @Suppress("UNCHECKED_CAST")
                c.crush = carried[7] as MutableMap<String, Double>
                @Suppress("UNCHECKED_CAST")
                c.tires = carried[8] as MutableMap<String, Double>
            }
            for (p in c.parts.values) {
                if (carried == null) {
                    p.mount = null
                    p.lastPose = null
                    p.shift = null
                    val mesh = p.mesh
                    if (mesh != null && mesh.dented) {
                        mesh.v = mesh.base.copyOf()
                        mesh.dented = false
                        mesh.changed = true
                    }
                    for (m in p.skins) {
                        if (m.dented) {
                            m.v = m.base.copyOf()
                            m.dented = false
                            m.changed = true
                        }
                    }
                    if (p.changed && mesh != null) {
                        mesh.v = mesh.base.copyOf()
                        mesh.changed = true
                    }
                    p.hinge = null
                    p.bend = null
                    p.changed = false
                    p.free = false
                } else {
                    p.bend = null
                }
            }
            refreshLiveMass(c)
        }
        cx = player.x - 490 * sin(player.yaw)
        cz = player.z - 490 * cos(player.yaw)
    }

    fun launch(keep: Boolean) {
        if (busy) return
        mode = Mode.TEST
        testButtonText = "Мастерская"
        reset(true, keep)
    }

    fun newHeat(n: Int) {
        heat = n
        if (n == 1) totals.fill(0.0)
        reset(false)
    }

    fun finish() {
        if (finalized) return
        finalized = true
        val alive = cars.filter { it.hp > 0 }
        for (c in cars) {
            if (c.hp > 0) c.score += (if (alive.size == 1) 650 else 150) + Math.round(c.hp * 2).toInt()
            totals[c.i] += c.score.toDouble()
        }
        val rows = ranked(false)
        val p = cars[sel]
        val place = rows.indexOf(p) + 1
        setState(State.OVER)
        messageText = if (heat == 3) {
            if (place == 1) "Чемпион серии" else "Итог серии · $place место"
        } else {
            "Раунд $heat / 3 · " + (if (p.hp <= 0) "Выбыл" else if (alive.size == 1) "Победа" else "Время вышло")
        }
        summaryText = "Выбивания: ${p.kos} · Очки: +${p.score} · Всего: ${totals[sel].let { if (it == Math.floor(it)) it.toLong() else it }}"
        boardText = rows.mapIndexed { index, c ->
            val place = index + 1
            buildString {
                append(place).append(" | ")
                append(fmt(c))
                if (c.hp <= 0) append(" x")
                append(" | +").append(c.score)
                append(" | ").append(totals[c.i].let { if (it == Math.floor(it)) it.toLong() else it })
                if (c.i == sel) append(" | mine")
            }
        }.joinToString("\n")
        boardRows = rows.mapIndexed { index, c ->
            BoardRow(
                place = index + 1,
                car = c.i,
                name = fmt(c),
                hp = c.hp,
                wrecked = c.hp <= 0,
                score = c.score,
                total = totals[c.i],
                player = c.i == sel,
            )
        }
        againText = if (heat < 3) "Следующий раунд" else "Новая серия"
    }

    fun award(a: IronYardCar, b: IronYardCar, loss: Double, closing: Double, share: Double, down: Boolean) {
        if (state != State.PLAYING || loss <= 0 || share < .14 || closing < 100) return
        val id = b.i
        if (time - (a.paid[id] ?: -2.0) < .42 && !down) return
        a.paid[id] = time
        a.chain = if (time - a.chainTime < 3.5) min(4, a.chain + 1) else 1
        a.chainTime = time
        val points = Math.round(loss * (5 + share * 5) * (1 + .2 * (a.chain - 1))).toInt() + (if (down) 350 else 0)
        a.score += points
        if (down) a.kos++
        val charge = min(100.0 - a.nos, Math.round(min(36.0, loss * 1.25 * share + 3) + (if (down) 20 else 0)).toDouble())
        a.nos += charge
        if (a.i == sel) {
            toast = (if (down) "ВЫБИВАНИЕ" else if (closing > 850) "МОЩНЫЙ ТАРАН" else "УДАР") + "  +$points"
            sub = fmt(b) + (if (a.chain > 1) "  /  СЕРИЯ x${a.chain}" else "") +
                (if (charge != 0.0) "  /  N2O +${charge.toInt()}" else "")
            until = time + 1.35
        }
    }

    private fun creditPinScore(a: IronYardCar, b: IronYardCar, loss: Double) {
        a.pinScoreTime = time
        val down = b.hp <= 0.0
        val pts = Math.round(loss * 3.5).toInt() + (if (down) 350 else 0)
        a.score += pts
        if (down) {
            a.kos++
            a.nos = min(100.0, a.nos + 8.0)
        }
        if (a.i == sel) {
            toast = (if (down) "ВЫБИВАНИЕ" else "ДАВЛЕНИЕ") + "  +$pts"
            sub = fmt(b) + "  /  ПРИЖАТИЕ"
            until = time + 1.2
        }
    }

    private fun creditBurnKo(a: IronYardCar, b: IronYardCar) {
        a.kos++
        a.score += 350
        a.nos = min(100.0, a.nos + 10.0)
        if (a.i == sel) {
            toast = "ВЫБИВАНИЕ  +350"
            sub = fmt(b) + "  /  ГОРЕНИЕ БАКА"
            until = time + 1.4
        }
    }

    // --------------------------------------------------------------- car damage

    fun bendKit(c: IronYardCar, x: Double, z: Double, dx: Double, dz: Double, force: Double, slide: Double) {
        for (p in c.parts.values) {
            if (p.free || p.off || p.skins.isEmpty()) continue
            val k = p.key.removePrefix("mod_")
            val rail = k == "ram" || k == "tail"
            val sill = k.startsWith("skirt")
            val wing = k == "spoiler"
            val armor = if (rail) (if (k == "ram") c.setup.F else c.setup.B) else if (sill) c.setup.side else 0.0
            val rad = if (rail) 66.0 else if (sill) 49.0 else 56.0
            val drag = IronYardMath.clip(slide / 100.0, -4.0, 4.0)
            val cap = if (rail) 19.0 else if (sill) 12.0 else 10.0
            for (m in p.skins) {
                var changed = false
                val v = m.v
                val base = m.base
                var j = 0
                while (j < v.size) {
                    val X = base[j] + p.px
                    val Y = base[j + 1] + p.py
                    val Z = base[j + 2] + p.pz
                    val dep = (X - x) * dx + (Z - z) * dz
                    val tan = (X - x) * dz - (Z - z) * dx
                    val u = 1 - (dep / 52.0).let { it * it } - (tan / rad).let { it * it } -
                        ((Y - (if (wing) 53.0 else 30.0)) / 49.0).let { it * it }
                    if (u <= 0) { j += 3; continue }
                    val q = u * u * force * (1 - .52 * armor)
                    val fold = sin(dep * .21 + tan * .155)
                    val push = (if (rail) 14.0 else if (sill) 10.0 else 8.0) + fold * 1.6
                    v[j] = (base[j] + IronYardMath.clip(v[j] - base[j] - q * (dx * push + dz * drag), -cap, cap)).toFloat()
                    v[j + 2] = (base[j + 2] + IronYardMath.clip(v[j + 2] - base[j + 2] - q * (dz * push - dx * drag), -cap, cap)).toFloat()
                    v[j + 1] = (base[j + 1] + IronYardMath.clip(v[j + 1] - base[j + 1] + q * (fold * 2.8 + 1.4), -min(6.0, Y - 2.0), 8.0)).toFloat()
                    changed = true
                    j += 3
                }
                if (changed) {
                    m.dented = true
                    m.changed = true
                }
            }
        }
    }

    /** Bounded body-panel vertex, kit-skin and hinge-shift deformation shared by live hits and wreck crushes. */
    private fun deformBodyPanels(
        c: IronYardCar, x: Double, z: Double, dx: Double, dz: Double,
        force: Double, slide: Double, shield: Double, graze: Boolean, endOn: Boolean, corner: Boolean,
    ) {
        for (p in c.parts.values) {
            val mesh = p.mesh
            if (mesh == null || p.free) continue
            val v = mesh.v
            val base = mesh.base
            val progressive = !dry && (c.i == sel || state == State.MENU) && force > .22 && !graze
            val src = if (progressive) (p.bend?.shown ?: v).copyOf() else null
            var dirty = false
            var j = 0
            while (j < v.size) {
                val X = base[j] + p.px
                val Y = base[j + 1] + p.py
                val Z = base[j + 2] + p.pz
                val depth = (X - x) * dx + (Z - z) * dz
                val tan = (X - x) * dz - (Z - z) * dx
                val wide = if (graze) 93.0 else if (corner) 50.0 else if (endOn) 89.0 else 66.0
                val reach = (if (endOn) 64.0 else 46.0) + min(force, 1.5) * 16.0
                val r = (depth / reach).let { it * it } + (tan / wide).let { it * it } +
                    ((Y - c.dims[0] * .71) / 55.0).let { it * it }
                if (r >= 1) { j += 3; continue }
                val isDoor = p.key.startsWith("door")
                val support = if (isDoor) IronYardMath.clip((32.0 - Z) / 16.0, 0.0, 1.0) else 1.0
                val frame = p.key.startsWith("frame")
                val f = (1 - r) * (1 - r) * force * (if (frame) (if (endOn) .54 else .83) else support)
                val fold = sin(.145 * depth + .027 * tan + .032 * Y) * IronYardMath.clip(1 - abs(tan) / 70.0, .15, 1.0)
                val crease = IronYardMath.clip((Y - 15) / 28.0, 0.0, 1.0)
                val push = 18.6 * shield + fold * 2.2
                val shear = IronYardMath.clip(slide / 65.0, -7.0, 7.0)
                val lift = crease * (2.1 + fold * 4.2 + 1.1 * sin(tan * .13))
                val cap = if (isDoor) 13.0 * support else 22.0
                v[j] = (base[j] + IronYardMath.clip(v[j] - base[j] - f * (dx * push + dz * shear), -cap, cap)).toFloat()
                v[j + 2] = (base[j + 2] + IronYardMath.clip(v[j + 2] - base[j + 2] - f * (dz * push - dx * shear), -34.0, 34.0)).toFloat()
                v[j + 1] = (base[j + 1] + IronYardMath.clip(v[j + 1] - base[j + 1] + f * lift, -8.0, 16.0)).toFloat()
                dirty = true
                j += 3
            }
            if (dirty) {
                p.changed = true
                mesh.dented = true
                mesh.changed = true
                p.bend = if (src != null) CarPart.Bend(src, src.copyOf(), time, .066 + .022 * min(1.7, force)) else null
            }
        }

        bendKit(c, x, z, dx, dz, force, slide)

        for (key in HINGE_KEYS) {
            val p = c.parts["mod_$key"] ?: c.parts[key] ?: continue
            if (p.off || p.free) continue
            val sidePart = key.startsWith("skirt")
            val r = hypot((p.px - x) / (if (sidePart) 33.0 else 66.0), (p.pz - z) / (if (sidePart) 81.0 else 52.0))
            if (r >= 1) continue
            val q = (1 - r * r) * (1 - r * r) * force * shield * (if (p.skins.isNotEmpty()) .32 else 1.0)
            val s = p.shift ?: CarPart.Shift().also { p.shift = it }
            s.x = IronYardMath.clip(s.x - dx * 9 * q, -12.0, 12.0)
            s.z = IronYardMath.clip(s.z - dz * 12 * q, -19.0, 19.0)
            s.y = IronYardMath.clip(s.y + q * (if (sidePart) -1.6 else 1.4), -4.0, 7.0)
            s.twist = IronYardMath.clip(s.twist + q * (x / c.w) * 10, -16.0, 16.0)
            p.changed = true
            p.lastPose = doubleArrayOf(p.px + s.x, p.py + s.y, p.pz + s.z)
        }
    }

    /**
     * Post-mortem structural battering of an already dead PLAYING wreck (hp == 0 stays 0).
     * Compacts nose/tail crush and flank outline, dents body meshes within the same hard
     * caps as live hits, and sheds hanging parts via deterministic strain thresholds so
     * battered wrecks become physically shorter/narrower and lighter. Never touches HP,
     * score, KOs, tank fire or attacker credit.
     */
    private fun wreckCrush(
        c: IronYardCar, nx: Double, nz: Double, px: Double, pz: Double,
        speed: Double, slide: Double, x: Double, z: Double, dx: Double, dz: Double,
        zone: String, endOn: Boolean, corner: Boolean, side: String,
    ) {
        val normal = IronYardMath.clip((speed - 48.0) / 540.0, 0.0, 2.0)
        val rub = IronYardMath.clip((abs(slide) - 145.0) / 850.0, 0.0, 1.0)
        val force = IronYardMath.clip(.67 * normal + .32 * normal * normal + .25 * rub, .08, 1.8) / sqrt(c.m)
        val graze = abs(slide) > max(190.0, speed * 1.38)

        c.damage[zone] = (c.damage[zone] ?: 0.0) + force * .5
        val ax = abs(x) / c.w
        if (endOn || corner) {
            val end = if (z > 0) "F" else "B"
            val comp = force * if (endOn) 2.8 else 1.6
            for ((label, offset) in listOf("L" to 1.0, "R" to -1.0)) {
                val weight = IronYardMath.clip(1 - abs(x / c.w - offset) * .59, .03, 1.0)
                val key = end + label
                c.crush[key] = min(21.0, (c.crush[key] ?: 0.0) + comp * weight)
            }
            c.crush[end] = min(17.0, (c.crush[end] ?: 0.0) + comp * (1 - .74 * ax))
        }

        deformBodyPanels(c, x, z, dx, dz, force * .85, slide, 1.0, graze, endOn, corner)

        val strainKey = "wreck_$zone"
        val acc = (c.strain[strainKey] ?: 0.0) + force * (if (graze) .55 else 1.0)
        c.strain[strainKey] = acc
        fun ejectPair(k: String) {
            val sg = if (dx >= 0.0) 1.0 else -1.0
            eject(c, k, force * .8, sg)
            eject(c, "mod_$k", force * .8, sg)
        }
        val end = if (z > 0) "F" else "B"
        if (endOn) {
            if (acc > 2.0) ejectPair(if (end == "F") "ram" else "tail")
            if (acc > 2.4 && end == "B") ejectPair("spoiler")
            if (acc > 3.0) ejectPair(if (end == "F") "hood" else "deck")
        }
        if (!endOn || corner) {
            if (acc > 2.3) ejectPair("skirt$side")
            if (acc > 3.0) ejectPair("door$side")
        }

        if (force > .35) {
            c.spark = IronYardCar.Spark(px, pz, time, force * .8, nx, nz, slide, graze)
            if (!dry) {
                soundEvents += org.oncraft.render.api.RenderIronYardSound(
                    kind = "hit",
                    x = px,
                    y = c.dims[0] * 0.6,
                    z = pz,
                    strength = (force * .7).coerceIn(0.15, 1.2),
                )
            }
        }
    }

    // --------------------------------------------------------- live vehicle mass

    private fun partDetached(c: IronYardCar, key: String): Boolean {
        val mod = c.parts["mod_$key"]
        return if (mod != null) mod.free else c.parts[key]?.free == true
    }

    /** Mass shed by currently ejected parts (in normalized units, 1.0 ~ 1500 kg reference). */
    private fun detachedMassUnits(c: IronYardCar): Double {
        var s = 0.0
        if (partDetached(c, "ram")) s += .026 + .030 * c.setup.F
        if (partDetached(c, "tail")) s += .020 + .026 * c.setup.B
        if (partDetached(c, "skirtL")) s += .006 + .007 * c.setup.side
        if (partDetached(c, "skirtR")) s += .006 + .007 * c.setup.side
        for (pos in listOf("FL", "FR", "BL", "BR")) if (partDetached(c, "wheel$pos")) s += .022
        if (partDetached(c, "doorL")) s += .012
        if (partDetached(c, "doorR")) s += .012
        if (partDetached(c, "hood")) s += .015
        if (partDetached(c, "deck")) s += .012
        for (f in listOf("fenderL", "fenderR")) if (partDetached(c, f)) s += .006
        for (q in listOf("quarterL", "quarterR")) if (partDetached(c, q)) s += .007
        if (partDetached(c, "spoiler")) s += .005 + .004 * c.setup.wing
        if (partDetached(c, "boost")) s += .004
        if (partDetached(c, "bar")) s += .006
        if (partDetached(c, "exhaust")) s += .004
        return s
    }

    /** PLAYING tracks shed armor/panel mass on the hull; MENU keeps assembled spec mass. */
    fun refreshLiveMass(c: IronYardCar) {
        c.m = if (state == State.PLAYING) {
            (c.fullMass - detachedMassUnits(c)).coerceAtLeast(c.fullMass * .75)
        } else {
            c.fullMass
        }
    }

    fun eject(c: IronYardCar, k: String, force: Double, side: Double) {
        val p = c.parts[k] ?: return
        if (p.free || p.off) return
        p.free = true
        if (state == State.PLAYING) refreshLiveMass(c)
        if (!dry) {
            val sYaw = sin(c.yaw)
            val bYaw = cos(c.yaw)
            soundEvents += org.oncraft.render.api.RenderIronYardSound(
                kind = "break",
                x = c.x + p.px * bYaw + p.pz * sYaw,
                y = c.hop + p.py,
                z = c.z + p.pz * bYaw - p.px * sYaw,
                strength = if (k.startsWith("wheel")) 1.1 else 0.9,
            )
        }
        c.loss++
        val s = sin(c.yaw)
        val b = cos(c.yaw)
        val pose = p.lastPose
        val x = pose?.get(0) ?: p.px
        val z = pose?.get(2) ?: p.pz
        val y = (pose?.get(1) ?: p.py) + c.hop
        val sg = if (x == 0.0) side else sign(x)
        val tire = k.startsWith("wheel")
        val panel = Regex("door|fender|quarter|hood|deck").containsMatchIn(k)
        val mass = if (tire) 1.2 else if (panel) 1.0 else .76
        val f = IronYardProps.Loose(
            piece = p,
            car = c,
            tire = tire,
            panel = panel,
            x = c.x + x * b + z * s,
            z = c.z + z * b - x * s,
            y = y,
            vx = c.vx * .52 + c.turn * z * .24 + sg * b * (100 + force * 78) + s * z * .48,
            vz = c.vz * .52 - sg * s * (100 + force * 78) + b * z * .48,
            vy = (84 + force * 93 + rng.next() * 52) / mass,
            angle = c.yaw,
            spin = (rng.next() - .5) * (if (tire) 3.0 else 9.0),
        )
        f.rad = if (tire) c.r else if (panel) 17.0 else 9.0
        props.loose += f
    }

    fun contact(c: IronYardCar, q: IronYardCar?, nx0: Double, nz0: Double, px: Double, pz: Double, penetration: Double = 0.0) {
        // Defensive unit normal: restitution formula assumes |n| = 1. Callers (SAT overlap,
        // wall ring) already supply unit normals; normalizing protects any future caller.
        val nLen = hypot(nx0, nz0)
        if (nLen < 1e-6) return
        val nx = nx0 / nLen
        val nz = nz0 / nLen
        val tx = nz
        val tz = -nx
        val rx = px - c.x
        val rz = pz - c.z
        val ux = if (q != null) px - q.x else 0.0
        val uz = if (q != null) pz - q.z else 0.0
        val I = 3.0 / (c.m * (c.w * c.w + c.l * c.l))
        val J = if (q != null) 3.0 / (q.m * (q.w * q.w + q.l * q.l)) else 0.0
        val inv = 1.0 / c.m + (if (q != null) 1.0 / q.m else 0.0)
        val vx = c.vx + c.turn * rz - (if (q != null) q.vx + q.turn * uz else 0.0)
        val vz = c.vz - c.turn * rx - (if (q != null) q.vz - q.turn * ux else 0.0)
        val speed = vx * nx + vz * nz
        val slide = vx * tx + vz * tz
        val A = rz * nx - rx * nz
        val B = if (q != null) uz * nx - ux * nz else 0.0
        val C = rz * tx - rx * tz
        val D = if (q != null) uz * tx - ux * tz else 0.0
        if (speed < 0) return
        val preC = c.hp
        val preQ = q?.hp
        val attack = max(0.0, c.vx * nx + c.vz * nz)
        val counter = if (q != null) max(0.0, -q.vx * nx - q.vz * nz) else 0.0
        val sum = max(1.0, attack + counter)
        val j = speed * (1.08 + .24 * exp(-speed / 360.0)) / (inv + I * A * A + J * B * B)
        // Sequential impulse (normal then friction), Box2D-style: normal impulse on an
        // angled lever also shifts tangential slip. Measuring slip AFTER applying normal
        // impulse and clamping friction magnitude to cancel (never overshoot) that slip
        // guarantees friction never reverses/accelerates tangential motion or creates KE.
        c.vx -= nx * j / c.m
        c.vz -= nz * j / c.m
        c.turn = IronYardMath.clip(c.turn - I * j * A, -4.7, 4.7)
        if (q != null) {
            q.vx += nx * j / q.m
            q.vz += nz * j / q.m
            q.turn = IronYardMath.clip(q.turn + J * j * B, -4.7, 4.7)
        }
        val rx2 = px - c.x; val rz2 = pz - c.z
        val ux2 = if (q != null) px - q.x else 0.0
        val uz2 = if (q != null) pz - q.z else 0.0
        val vxPost = c.vx + c.turn * rz2 - (if (q != null) q.vx + q.turn * uz2 else 0.0)
        val vzPost = c.vz - c.turn * rx2 - (if (q != null) q.vz - q.turn * ux2 else 0.0)
        val slidePost = vxPost * tx + vzPost * tz
        val ftCap = min(.38 * j, abs(slidePost) / (inv + I * C * C + J * D * D))
        val ft = sign(slidePost) * max(0.0, ftCap)
        val fx = tx * ft
        val fz = tz * ft
        c.vx -= fx / c.m
        c.vz -= fz / c.m
        c.turn = IronYardMath.clip(c.turn - I * ft * C, -4.7, 4.7)
        if (q != null) {
            q.vx += fx / q.m
            q.vz += fz / q.m
            q.turn = IronYardMath.clip(q.turn + J * ft * D, -4.7, 4.7)
        }
        val loadC = min(1250.0, .34 * speed + .66 * j / c.m * (if (q != null) 1.7 else .84))
        hit(c, nx, nz, px, pz, loadC, slide, speed)
        if (q != null) {
            val loadQ = min(1250.0, .34 * speed + .66 * j / q.m * 1.7)
            hit(q, -nx, -nz, px, pz, loadQ, slide, speed)
            // Sustained pin/squeeze pressure (PLAYING): below impact speed threshold cars
            // pressed hard by active engine throttle exert real crush force. Route modest
            // load through hit() so zone cooldown (0.24s), bumper shield and mount wear
            // naturally bound pressure damage (~3-5 HP/s under full press, not zero and
            // not a melt). Direct contact() calls default penetration=0 and stay pure.
            if (state == State.PLAYING && penetration >= .15 && speed < 73.0) {
                val pushC = max(0.0, c.lastAc * (sin(c.yaw) * nx + cos(c.yaw) * nz))
                val pushQ = max(0.0, -q.lastAc * (sin(q.yaw) * nx + cos(q.yaw) * nz))
                val totalPush = pushC + pushQ
                if (totalPush > .25) {
                    val pinLoad = 82.0 + 28.0 * min(2.0, totalPush)
                    if (pushC >= .2) {
                        val hpBeforePin = q.hp
                        hit(q, -nx, -nz, px, pz, pinLoad, 0.0, pinLoad)
                        val lossPin = hpBeforePin - q.hp
                        if (lossPin > 0.0) {
                            q.lastAttackerIdx = c.i; q.lastAttackTime = time
                            if (time - c.pinScoreTime >= .5 || q.hp <= 0.0) creditPinScore(c, q, lossPin)
                        }
                    }
                    if (pushQ >= .2) {
                        val hpBeforePin = c.hp
                        hit(c, nx, nz, px, pz, pinLoad, 0.0, pinLoad)
                        val lossPin = hpBeforePin - c.hp
                        if (lossPin > 0.0) {
                            c.lastAttackerIdx = q.i; c.lastAttackTime = time
                            if (time - q.pinScoreTime >= .5 || c.hp <= 0.0) creditPinScore(q, c, lossPin)
                        }
                    }
                }
            }
            if (state == State.PLAYING && speed > 360.0) {
                // Only real slams (closing > ~26 km/h, not bumper rubs at 12 km/h) send AI
                // cars to open interior space (~560 u from impact, inside ring) for a
                // clean run-up instead of perpetual flee-recharge cycles.
                for ((a, other) in listOf(c to q, q to c)) {
                    if (a.i == sel) continue
                    var vxA = a.x - px
                    var vzA = a.z - pz
                    var vl = hypot(vxA, vzA)
                    if (vl < 1.0) {
                        vxA = a.x - other.x
                        vzA = a.z - other.z
                        vl = hypot(vxA, vzA).coerceAtLeast(1.0)
                    }
                    var tx = px + (vxA / vl) * 560.0
                    var tz = pz + (vzA / vl) * 560.0
                    val tr = hypot(tx, tz)
                    if (tr > 820.0) {
                        tx *= 820.0 / tr
                        tz *= 820.0 / tr
                    }
                    a.evadeX = tx
                    a.evadeZ = tz
                    a.cool = max(a.cool, 1.05)
                }
            }
            if (preC > 0 && preQ != null && preQ > 0) {
                award(c, q, preQ - q.hp, speed, attack / sum, q.hp <= 0)
                award(q, c, preC - c.hp, speed, counter / sum, c.hp <= 0)
            }
            if (preQ != null && q.hp < preQ) { q.lastAttackerIdx = c.i; q.lastAttackTime = time }
            if (c.hp < preC) { c.lastAttackerIdx = q.i; c.lastAttackTime = time }
        }
    }

    @JvmOverloads
    fun hit(
        c: IronYardCar,
        nx: Double,
        nz: Double,
        px: Double,
        pz: Double,
        speed: Double,
        slide: Double,
        closing: Double,
        ignoreZoneCooldown: Boolean = false,
    ) {
        val sn = sin(c.yaw)
        val cs = cos(c.yaw)
        val x = IronYardMath.clip((px - c.x) * cs - (pz - c.z) * sn, -c.w, c.w)
        val z = IronYardMath.clip((px - c.x) * sn + (pz - c.z) * cs, -c.l, c.l)
        val dx = nx * cs - nz * sn
        val dz = nx * sn + nz * cs
        val side = if (x >= 0) "L" else "R"
        val end = if (z > 0) "F" else "B"
        val endOn = abs(dz) > .68
        val ax = abs(x) / c.w
        val az = abs(z) / c.l
        val corner = if (endOn) ax > .47 else az > .38
        val zone = if (corner) end + side else if (endOn) end else side
        val graze = abs(slide) > max(190.0, speed * 1.38)
        // In active derby rounds consecutive hits on the same zone need a real rebound
        // window (and grazing needs some normal load, not zero-pressure rubbing) so a
        // melee scrum does not apply 8 hits/sec on one door. Crash lab (MENU) is unchanged.
        val zoneCooldown = if (state == State.PLAYING) (if (graze) .32 else .24) else (if (graze) .19 else .115)
        val grazeMinLoadOk = state != State.PLAYING || !graze || speed >= 45.0
        if (ignoreZoneCooldown) {
            // Explosion overpressure has its own blast-interval gate in props.explode and
            // must neither be swallowed by bumper cooldown nor block follow-up rams.
            if (c.hp <= 0 || speed < 30.0) return
        } else {
            // PLAYING global shock spacing: zone cooldown alone lets a 4-car pileup hit
            // 4 different zones on adjacent ticks (40+ HP in 0.03s). A 75ms shock interval
            // lets hull crumple absorb simultaneous contacts sequentially instead of an
            // instant multi-zone alpha-strike. Explosions bypass via ignoreZoneCooldown
            // and MENU crash lab keeps pure per-zone calibration. Dead PLAYING wrecks use
            // a longer 0.45s structural battering cadence and never lose HP (already 0).
            val globalShockOk = state != State.PLAYING || time - c.lastShockTime >= .12
            val deadPlay = state == State.PLAYING && c.hp <= 0.0
            val cd = if (deadPlay) .45 else zoneCooldown
            if ((speed < 73 && !graze) || !grazeMinLoadOk || !globalShockOk ||
                time - (c.last[zone] ?: -1.0) < cd || (c.hp <= 0.0 && !deadPlay)) return
            if (deadPlay) {
                // Post-mortem bodywork deformation only on genuine hard impacts (not
                // gentle plowing or rubbing): dents panels, compacts hull outline, sheds
                // heavy-hanging parts via deterministic strain thresholds. No HP/score/KO.
                if (speed >= 150.0 && closing >= 100.0 && (!graze || speed >= 190.0)) {
                    c.last[zone] = time
                    c.lastShockTime = time
                    wreckCrush(c, nx, nz, px, pz, speed, slide, x, z, dx, dz, zone, endOn, corner, side)
                }
                return
            }
            c.last[zone] = time
            if (state == State.PLAYING) c.lastShockTime = time
        }
        // Only heavy nose/tail slams trigger a brief recovery reverse (never on side scrapes
        // or medium hits, where backing away made AI passive and slow). Never re-arm mid-reverse.
        if (c.i != sel && endOn && speed > 560.0 && c.reverse <= 0.0) c.reverse = .35 + rng.next() * .25
        val normal = IronYardMath.clip((speed - 48) / 540.0, 0.0, 2.0)
        val rub = IronYardMath.clip((abs(slide) - 145) / 850.0, 0.0, 1.0)
        // PLAYING: paint-scraping rub damage also needs real normal pressure against the
        // obstacle (`closing` = true normal velocity). A shallow 5 deg wall graze at high
        // tangential speed should hurt less than a steep 35 deg scrape, not equal it.
        val rubPressure = if (state == State.PLAYING && graze) IronYardMath.clip(closing / 150.0, .2, 1.0) else 1.0
        // Nitro over-speed slam factor (PLAYING car impacts): loadC and normal saturate
        // around ~1128 loadC, flattening head-on damage from ~1400 u/s to 2800 u/s. Scale
        // force continuously for real normal closing above 1150 u/s (~83 km/h) so nitro
        // collisions above that threshold stay proportionally dangerous. Explosions use
        // their own overpressure model and are untouched.
        val overShock = if (state == State.PLAYING && !ignoreZoneCooldown)
            IronYardMath.clip((closing - 1150.0) / 1600.0, 0.0, 1.5) else 0.0
        val force = IronYardMath.clip(.67 * normal + .32 * normal * normal + .27 * rub * rubPressure, .052, 2.05) / sqrt(c.m) * (1.0 + .55 * overShock)
        if (c.i != sel && state == State.PLAYING && force > .45) c.seek = min(c.seek, .18)
        val d = (c.damage[zone] ?: 0.0) + force
        c.damage[zone] = d
        val F = end == "F"
        val guardKey = if (F) "ram" else "tail"
        val guard = c.parts["mod_$guardKey"] ?: c.parts[guardKey]
        val armor = endOn && guard != null && !guard.free && !guard.off
        val wear = IronYardMath.clip(guard?.mount?.let { if (side == "L") it[0] else it[1] } ?: 0.0, 0.0, 1.0)
        val protection = if (F) c.setup.F else c.setup.B
        val skirt = c.parts["mod_skirt$side"] ?: c.parts["skirt$side"]?.takeIf { !it.off }
        // PLAYING: mount fatigue degrades bumper shielding quadratically (slightly bent
        // brackets still hold a working bumper; a dangling bumper keeps only part of it),
        // whereas MENU crash lab keeps its original linear wear calibration.
        val wearLoss = if (state == State.PLAYING) wear * wear * .65 else wear * .88
        val shield = if (armor) IronYardMath.mix(.89 - .29 * protection, 1.0, wearLoss)
        else if (!endOn && skirt != null && !skirt.free) 1 - .21 * c.setup.side else 1.0
        // Crumple-zone bottoming-out (PLAYING): fresh crumple space folds and absorbs
        // impact energy; once crush approaches its stroke limit (17 center / 21 corner),
        // the compacted steel stack stiffens and transmits much higher load to the cell.
        // Quadratic onset keeps early/mid damage near baseline. MENU lab keeps old loss.
        val crumpleNow = if (endOn || corner) (c.crush[zone] ?: 0.0) else 0.0
        val crumpleCap = if (corner) 21.0 else 17.0
        val compaction = IronYardMath.clip(crumpleNow / crumpleCap, 0.0, 1.0)
        val stiffening = if (state == State.PLAYING) 1.0 + (if (armor) .22 else .38) * compaction * compaction else 1.0
        val loss = force * (if (endOn) (if (F) 11.0 else 13.0) else if (corner) 15.0 else 19.0) *
            shield * stiffening * (1 + min(.3, .11 * (d - force)))
        c.hp = max(0.0, c.hp - loss)
        // Fuel tank vulnerability (PLAYING rear zones B/BL/BR): tank sits behind rear axle.
        // Intact rear bumper armor absorbs part of the blow; a bare and bottomed-out rear
        // crushes tank straps/shell quickly. Tank is breached below 0.35 integrity.
        var tankBreachNow = false
        if (state == State.PLAYING && zone.startsWith("B")) {
            val rearGuard = c.parts["mod_tail"] ?: c.parts["tail"]
            val rearProtected = rearGuard != null && !rearGuard.free && !rearGuard.off
            val tankShield = if (rearProtected) (.85 - .30 * c.setup.B) else 1.0
            // Quadratic in force: scraping a tank is mostly cosmetic, while hard concentrated
            // rear blows tear tank shell/straps; heavy compaction of crumple multiplies punch-through.
            val tankWear = force * force * (if (endOn) .20 else .14) * tankShield * (.85 + .5 * compaction)
            val beforeTank = c.tankIntegrity
            c.tankIntegrity = max(0.0, beforeTank - tankWear)
            if (beforeTank >= .35 && c.tankIntegrity < .35) {
                tankBreachNow = true
                if (!dry) {
                    soundEvents += org.oncraft.render.api.RenderIronYardSound(
                        kind = "break",
                        x = c.x - sn * c.l * .8,
                        y = c.dims[0] * .4,
                        z = c.z - cs * c.l * .8,
                        strength = 1.0,
                    )
                }
            }
        }
        if (state == State.PLAYING) {
            c.rollV = IronYardMath.clip(c.rollV + dx * force * 95.0 * IronYardCar.cgTrackFactor(c), -145.0, 145.0)
            c.pitchV = IronYardMath.clip(c.pitchV - dz * force * 62.0, -95.0, 95.0)
            if (force > .55) c.up = max(c.up, force * (if (corner) 92.0 else 64.0))
        } else {
            c.rollV = IronYardMath.clip(c.rollV + dx * force * 54, -105.0, 105.0)
            c.pitchV = IronYardMath.clip(c.pitchV - dz * force * 34, -67.0, 67.0)
            if (force > .78) c.up = max(c.up, force * (if (corner) 56.0 else 36.0))
        }
        c.lastHit = (if (graze) "Скользящий · " else "") + IronYardData.damageName[zone] + "  -" + kotlin.math.ceil(loss).toInt()
        c.lastTime = time
        if (tankBreachNow) c.lastHit = "Пробит топливный бак!"
        if (c.i == sel && closing > peak) {
            peak = closing
            lastZone = zone
        }
        if (state == State.MENU && impactTime < 0) {
            impactTime = time
            impactPoint = doubleArrayOf(px, pz)
        }
        if (F && az > .4) c.engine = min(1.0, c.engine + force * (if (endOn) .255 else .095) * shield)

        if (endOn || az > .54) {
            // PLAYING: crumple stroke lasts ~4-5 solid rams instead of bottoming out in 2,
            // so nose crush distributes progressively and radiators of moderately dented
            // noses are not all pushed to instant max-crush overheating. MENU lab unchanged.
            val comp = force * shield * if (state == State.PLAYING) (if (endOn) 4.6 else 2.4) else (if (endOn) 9.0 else 3.8)
            for ((label, offset) in listOf("L" to 1.0, "R" to -1.0)) {
                val weight = IronYardMath.clip(1 - abs(x / c.w - offset) * .59, .03, 1.0)
                val key = end + label
                c.crush[key] = min(21.0, (c.crush[key] ?: 0.0) + comp * weight)
            }
            c.crush[end] = min(17.0, (c.crush[end] ?: 0.0) + comp * (1 - .74 * ax))
        }
        val wheel = end + side
        val nearWheel = hypot(abs(x) - c.w, abs(z) - axle(c))
        val wheelLoad = force * IronYardMath.clip(1 - nearWheel / (c.r * 3.35), 0.0, 1.0) *
            (1.04 + .34 * c.setup.spring) * (if (skirt != null && !skirt.free && !endOn) 1 - .16 * c.setup.side else 1.0) *
            (if (state == State.PLAYING) .9 else 1.0)
        c.susp[wheel] = min(2.5, (c.susp[wheel] ?: 0.0) + wheelLoad)
        if (wheelLoad > .24) {
            val tireStress = wheelLoad * (1.08 - .26 * c.setup.tire)
            if ((c.susp[wheel] ?: 0.0) > .68 && tireStress > .43 && (c.tires[wheel] ?: 0.0) > .26) {
                c.tires[wheel] = max(.22, (c.tires[wheel] ?: 0.0) - tireStress * .77)
                if ((c.tires[wheel] ?: 0.0) < .52) c.lastHit = "Прокол · " + IronYardData.damageName[wheel]
            }
            val opposite = end + (if (side == "L") "R" else "L")
            c.susp[opposite] = min(2.5, (c.susp[opposite] ?: 0.0) + wheelLoad * .08)
            c.rollV += IronYardMath.clip(dx * wheelLoad * 14, -24.0, 24.0)
        }

        c.spark = IronYardCar.Spark(px, pz, time, force, nx, nz, slide, graze)
        if (!dry && force > 0.12) {
            soundEvents += org.oncraft.render.api.RenderIronYardSound(
                kind = "hit",
                x = px,
                y = c.dims[0] * 0.6,
                z = pz,
                strength = force.coerceIn(0.15, 2.0),
            )
        }
        if (c.i == sel) {
            count++
            if (!dry) {
                val amp = IronYardMath.clip(force * .8, .08, 1.5) * (if (graze) .54 else 1.0)
                val prev = pulse
                if (prev == null || clock - prev.t > .12 || amp > prev.amp) {
                    pulse = Pulse(clock, amp, nx, nz, dx, dz, graze)
                    if (state == State.PLAYING && force > .85 && !graze && !reduced) slow = .072
                }
            }
        }

        deformBodyPanels(c, x, z, dx, dz, force, slide, shield, graze, endOn, corner)

        fun drop(k: String) {
            val sideSign = if (x >= 0) 1.0 else -1.0
            eject(c, k, force, sideSign)
            eject(c, "mod_$k", force, sideSign)
        }
        fun shatter(k: String) {
            val p = c.parts[k] ?: return
            if (p.free) return
            p.free = true
            if (GLASS_RE.containsMatchIn(k)) {
                c.shards = IronYardCar.Shards(
                    x = c.x + p.px * cs + p.pz * sn,
                    y = p.py,
                    z = c.z + p.pz * cs - p.px * sn,
                    t = time,
                    vx = c.vx * .26 + nx * 42,
                    vz = c.vz * .26 + nz * 42,
                )
            }
        }
        fun mount(key: String, value: Double): Boolean {
            val p = c.parts["mod_$key"] ?: c.parts[key] ?: return false
            if (p.free || p.off) return false
            val t = p.mount ?: doubleArrayOf(0.0, 0.0).also { p.mount = it }
            val level = if (key == "ram") c.setup.F else c.setup.B
            // PLAYING bumpers are structural derby armor: reinforced brackets must survive
            // several solid rams, scaling from ~3 rams at level 0 to ~6-7 at level 9
            // (heavy ~70+ km/h slams still tear them off in 2-4 hits).
            val strength = if (state == State.PLAYING) 2.0 + 2.6 * level else .73 + .64 * level
            val offset = IronYardMath.clip(x / c.w, -1.0, 1.0)
            val load = value * force / strength
            val near = if (offset >= 0) 0 else 1
            val far = if (near == 0) 1 else 0
            t[near] += load * (.72 + .38 * abs(offset))
            t[far] += load * (.72 - .57 * abs(offset))
            val first = max(t[0], t[1])
            val second = min(t[0], t[1])
            val failed = if (state == State.PLAYING) {
                second >= 1.0 || first >= 1.85 || (first >= 1.25 && second >= .85)
            } else {
                second >= 1 || first > 2.15 || (first > 1.12 && second > .77)
            }
            if (failed) {
                drop(key)
                return true
            }
            if (first > .18) {
                p.changed = true
                p.hinge = CarPart.Hinge(
                    a = p.hinge?.a ?: 0.0,
                    v = min(130.0, force * 85),
                    goal = IronYardMath.clip(first * 6 + abs(t[0] - t[1]) * 8, 1.0, 15.0),
                    side = if (t[0] >= t[1]) 1.0 else -1.0,
                )
                if (first >= 1) c.lastHit = IronYardData.damageName[zone] + " · сорвано крепление"
            }
            return false
        }
        fun stress(key: String, value: Double, limit: Double, hinge: Double = 0.0): Boolean {
            val t = (c.strain[key] ?: 0.0) + force * value
            c.strain[key] = t
            if (t >= limit) {
                drop(key)
                return true
            }
            if (t > limit * .29 && hinge != 0.0) {
                for (k in listOf(key, "mod_$key")) {
                    val p = c.parts[k] ?: continue
                    if (p.free || p.off) continue
                    p.hinge = CarPart.Hinge(
                        a = p.hinge?.a ?: 0.0,
                        v = force * 110,
                        goal = hinge * min(.98, t / limit),
                        side = if (x >= 0) 1.0 else -1.0,
                    )
                    p.changed = true
                }
            }
            return false
        }

        if (endOn || az > .48) {
            val f = if (endOn) 1.0 else IronYardMath.clip((az - .38) * 1.8, .2, .95)
            val key = if (F) "ram" else "tail"
            val light = if (F) "lamp" else "red"
            if (ax > .12) stress(light + side, f, .39)
            if (ax < .46) {
                stress(light + "L", f * .57, .58)
                stress(light + "R", f * .57, .58)
            }
            if (mount(key, f)) {
                if (F) drop("bull")
                else {
                    drop("exhaust")
                    for (k in listOf("pipe1", "pipe-1", "tip1", "tip-1")) shatter(k)
                }
            }
            if (F && stress("mask", f * (if (corner) .57 else 1.0), 1.38)) {
                drop("lampL")
                drop("lampR")
            }
            if (!F && (c.parts["spoiler"] != null || c.parts["mod_spoiler"] != null)) {
                stress("spoiler", f * (.7 + .45 * c.setup.wing), 1.25)
            }
            if (d * f > 1.04) shatter(if (F) "wind" else "rear")
            if (stress(if (F) "hood" else "deck", f * (if (corner) .68 else 1.0), if (F) 2.08 else 1.68, if (F) 16.0 else 14.0)) {
                drop(if (F) "boost" else "spoiler")
            }
            if (corner) stress((if (F) "fender" else "quarter") + side, 1.0, 1.47)
        }
        if (!endOn || ax > .72) {
            val center = IronYardMath.clip(1.25 - az * 1.35, .04, 1.0)
            if (d * center > .58) shatter("port$side")
            if (state == State.PLAYING) {
                // Side skirts spread side-load by `shield`; armored sills must survive
                // multiple side impacts instead of tearing off on the very first T-bone.
                stress("skirt$side", center * shield * (.72 - .26 * c.setup.side), .95 + .85 * c.setup.side)
            } else {
                stress("skirt$side", center + .23, .65 + .52 * c.setup.side)
            }
            if (stress("door$side", center * shield, 1.66, 29.0)) shatter("port$side")
            if (d > 1.55) {
                drop("bar")
                drop("rails")
            }
        }
        val detachThreshold = (if (state == State.PLAYING) 1.95 else 1.73) + .36 * c.setup.tire
        if ((c.susp[wheel] ?: 0.0) > detachThreshold && c.broken == null) {
            drop("wheel$wheel")
            c.broken = wheel
            c.susp[wheel] = 2.5
            c.tires[wheel] = 0.0
        }
        if (c.hp <= 0) {
            drop("bar")
            drop("boost")
            drop("spoiler")
            shatter("wind")
        }
        if (state == State.MENU && c.i == sel) {
            statusText = IronYardData.labelsHit.getOrElse(angleTestIndex) { IronYardData.labelsHit[0] } +
                " / " + Math.round(closing * .072) + " КМ/Ч · " + c.lastHit + " · Потери: " + c.loss
        }
    }

    // ------------------------------------------------------------------ driving

    fun drive(c: IronYardCar, h: Double) {
        val yawAtStart = c.yaw
        val s = sin(c.yaw)
        val b = cos(c.yaw)
        var forward = c.vx * s + c.vz * b
        var ac = 0.0
        var steer = 0.0
        var brake = false
        var leftFoot = false
        c.cool -= h
        c.reverse -= h
        c.seek -= h
        if (c.landRecover > 0.0) c.landRecover = max(0.0, c.landRecover - h)

        if (state == State.PLAYING && c.hp > 0) {
            if (c.i == sel) {
                val wPed = held("KeyW", "ArrowUp")
                val sPed = held("KeyS", "ArrowDown")
                // Left-foot braking (PLAYING): holding W + S together on a forward-moving
                // car applies firm partial service brake while keeping a small throttle
                // trickle (instead of pedals cancelling to pure coast). Below 15 u/s it
                // becomes stationary hold-brake rather than reverse-drive, so releasing W
                // (S alone) is still what engages reverse gear cleanly.
                leftFoot = wPed && sPed && forward > 15.0 && c.hop <= 2.0
                ac = if (leftFoot) .25 else (if (wPed) 1.0 else 0.0) - (if (sPed) 1.0 else 0.0)
                steer = (if (held("KeyA", "ArrowLeft")) 1.0 else 0.0) - (if (held("KeyD", "ArrowRight")) 1.0 else 0.0)
                brake = keys.contains("Space")
            } else {
                val currentTarget = c.target
                if (c.seek <= 0 || currentTarget == null || currentTarget.hp <= 0) {
                    val possible = cars.filter { it !== c && it.hp > 0 }
                    var best = Double.POSITIVE_INFINITY
                    for (q in possible) {
                        val d = hypot(c.x - q.x, c.z - q.z)
                        val heading = IronYardMath.wrap(atan2(q.x - c.x, q.z - c.z) - c.yaw)
                        // Prefer targets at ramming run-up distance over hugging a point-blank
                        // hull where cars can only push each other at walking pace.
                        val closePenalty = if (d < 260.0) 1.35 else 1.0
                        // Prefer finishing crippled opponents (blood-in-water) instead of
                        // spreading equal hits across 8 healthy cars and timing out.
                        val hpFactor = (.72 + .28 * (q.hp / 100.0)) * (if (q.hp < 30.0) .78 else 1.0)
                        val score = d * (.86 + rng.next() * .28) *
                            (.92 + .35 * abs(heading)) * closePenalty * hpFactor
                        if (score < best) {
                            best = score
                            c.target = q
                        }
                    }
                    c.seek = 1.1 + rng.next() * 1.7
                }
                val t = c.target
                if (t != null) {
                    val lead = IronYardMath.clip(hypot(t.x - c.x, t.z - c.z) / 1450.0, .06, .39)
                    val offset = (c.i % 3 - 1) * axle(t) * .65
                    val delta = IronYardMath.wrap(
                        atan2(
                            t.x + lead * t.vx + offset * sin(t.yaw) - c.x,
                            t.z + lead * t.vz + offset * cos(t.yaw) - c.z,
                        ) - c.yaw,
                    )
                    steer = IronYardMath.clip(delta * 2.5, -1.0, 1.0)
                    ac = if (abs(delta) > 1.3) .48 else .9
                    if (c.cool > 0.0 && c.reverse <= 0.0) {
                        // Committed run-out to the open-space evade point chosen in contact().
                        val evDelta = IronYardMath.wrap(atan2(c.evadeX - c.x, c.evadeZ - c.z) - c.yaw)
                        val evDist = hypot(c.evadeX - c.x, c.evadeZ - c.z)
                        steer = IronYardMath.clip(evDelta * 2.2, -1.0, 1.0)
                        ac = if (abs(evDelta) > 1.45) .7 else 1.0
                        if (evDist < 170.0) c.cool = min(c.cool, 0.1)
                    } else if (c.reverse <= 0.0) {
                        // Local obstacle avoidance: steer around non-target hulls sitting in the
                        // charge lane instead of shoving into them nose-first at walking speed.
                        val sbYaw = sin(c.yaw)
                        val cbYaw = cos(c.yaw)
                        var avoid = 0.0
                        for (q in cars) {
                            if (q === c || !q.active || q === c.target) continue
                            val dx = q.x - c.x
                            val dz = q.z - c.z
                            if (dx * dx + dz * dz > 300.0 * 300.0) continue
                            val lx = dx * cbYaw - dz * sbYaw
                            val lz = dx * sbYaw + dz * cbYaw
                            if (lz < -10.0 || lz > 260.0) continue
                            val halfW = c.w + q.w + 22.0
                            if (abs(lx) >= halfW) continue
                            val longFactor = IronYardMath.clip(1.0 - lz / 260.0, 0.0, 1.0)
                            val latFactor = IronYardMath.clip(1.0 - abs(lx) / halfW, 0.0, 1.0)
                            val dir = if (lx > 8.0) -1.0 else if (lx < -8.0) 1.0 else (if (c.i % 2 == 0) 1.0 else -1.0)
                            avoid += dir * longFactor * latFactor * 2.1
                        }
                        if (abs(avoid) > .05) {
                            steer = IronYardMath.clip(steer + avoid, -1.0, 1.0)
                            ac = maxOf(ac, .82)
                        }
                    }
                    // Stuck timer measures failed FORWARD progress only (never during reverse).
                    c.stuck = if (c.reverse <= 0.0 && ac > 0.0 && abs(forward) < 120) c.stuck + h else 0.0
                    if (c.reverse <= 0.0 && (
                        c.stuck > .55 ||
                            (hypot(c.x, c.z) > 975 && c.x * s + c.z * b > 0 && c.reverse < -.6)
                        )
                    ) {
                        c.reverse = 1.05
                        c.stuck = 0.0
                    }
                    if (c.reverse > 0.0) {
                        ac = -1.0
                        steer = -steer
                    }
                }
            }
        }

        c.rearm = max(0.0, c.rearm - h)
        val targetRef = c.target
        val want = if (c.i == sel) held("ShiftLeft", "ShiftRight") else (
            targetRef != null && hypot(c.x + 350 * s, c.z + 350 * b) < 925 && c.reverse <= 0 &&
                abs(steer) < .38 && hypot(c.x - targetRef.x, c.z - targetRef.z) > 310 &&
                c.nos > (if (c.boost) 0.0 else 35.0)
            )
        c.boost = state == State.PLAYING && c.hp > 0 && want && c.rearm <= 0 &&
            c.nos > (if (c.boost) 0.0 else 5.0) && forward >= -5 && ac >= 0 && !brake
        if (c.boost) {
            ac = 1.0
            c.nos = max(0.0, c.nos - c.setup.drain * h)
            if (c.nos == 0.0) c.rearm = 1.3
        } else if (state == State.PLAYING && c.hp > 0 && c.nos < 18) {
            c.nos = min(18.0, c.nos + 1.6 * h)
        }
        for (key in TIRE_KEYS) {
            val p = c.tires[key] ?: 1.0
            if (p < .99 && p > .12) {
                c.tires[key] = max(.12, p - h * (.13 + .25 * abs(forward) / 900.0) * (1 - .35 * c.setup.tire))
            }
        }
        val flatF = 2.0 - (c.tires["FL"] ?: 1.0) - (c.tires["FR"] ?: 1.0)
        val flatR = 2.0 - (c.tires["BL"] ?: 1.0) - (c.tires["BR"] ?: 1.0)
        // Braking grip demand (PLAYING, wheels on ground): service brake while slowing
        // forward motion (or handbrake while rolling forward) consumes tire grip budget.
        val brakeGripDemand = if (state == State.PLAYING && c.hp > 0.0 && c.hop <= 2.0) {
            when {
                ac * forward < 0.0 && abs(forward) > 8.0 -> IronYardMath.clip(-ac, 0.0, 1.0)
                leftFoot && forward > 15.0 -> .55
                brake && forward > 20.0 -> 1.0
                else -> 0.0
            }
        } else 0.0
        // Drive-axle tire traction load (PLAYING) by drivetrain layout: LSD-style blend of
        // min and mean tire grip on the DRIVEN axle pair (rear for RWD, front for FWD, both
        // averaged for AWD with gentler 0.34 loss coefficient). RWD values and expressions
        // are unchanged bit-for-bit. Used for drive traction limit and burnout skid flag.
        val driveLayout = IronYardData.driveLayoutFor(c.i)
        val blRear = c.tires["BL"] ?: 1.0
        val brRear = c.tires["BR"] ?: 1.0
        val flTire = c.tires["FL"] ?: 1.0
        val frTire = c.tires["FR"] ?: 1.0
        val effRearTire = .6 * min(blRear, brRear) + .4 * (.5 * (blRear + brRear))
        val effFrontTire = .6 * min(flTire, frTire) + .4 * (.5 * (flTire + frTire))
        val effDriveTire = when (driveLayout) {
            IronYardData.DriveLayout.RWD -> effRearTire
            IronYardData.DriveLayout.FWD -> effFrontTire
            IronYardData.DriveLayout.AWD -> .5 * (effRearTire + effFrontTire)
        }
        val driveWearLoad = if (state == State.PLAYING)
            IronYardMath.clip((1.0 - effDriveTire) / .88, 0.0, 1.0) else 0.0
        val driveWearCoeff = if (driveLayout == IronYardData.DriveLayout.AWD) .34 else .44
        val rearTractionFactor = if (state == State.PLAYING)
            (1.0 - driveWearCoeff * min(1.0, driveWearLoad * (if (c.boost) 1.3 else 1.0))).coerceAtLeast(.35) else 1.0
        val pull = (c.tires["FR"] ?: 1.0) + (c.tires["BR"] ?: 1.0) - (c.tires["FL"] ?: 1.0) - (c.tires["BL"] ?: 1.0)
        val setup = c.setup
        // PLAYING airborne flag: wheels clearly off asphalt (hop > 2). Without tire contact
        // patch there is no tire thrust, braking force, lateral grip or steering bite.
        val airborne = state == State.PLAYING && c.hop > 2.0
        val spoilerPart = c.parts["mod_spoiler"] ?: c.parts["spoiler"]
        val wing = if (spoilerPart == null || spoilerPart.free || spoilerPart.off) 0.0 else setup.wing
        // Torn intake/blower part weakens engine drive even at stock hood level (was 0
        // penalty when setup.motor == 0) and leaks/weakens nitro injection pressure:
        // boost top-end bonus keeps only 55% of its excess, and nitro runs hotter above.
        val blowerDamaged = (c.parts["mod_boost"] ?: c.parts["boost"])?.free == true
        val motorLoss = if (blowerDamaged) (.05 + setup.motor * .085) else 0.0
        val FL = c.susp["FL"] ?: 0.0
        val FR = c.susp["FR"] ?: 0.0
        val BL = c.susp["BL"] ?: 0.0
        val BR = c.susp["BR"] ?: 0.0
        val front = min(1.0, (FL + FR) / 3.1)
        val rear = min(1.0, (BL + BR) / 3.3)
        // Engine thermal model (PLAYING only, Newton's law of cooling): radiator efficiency
        // drops with front crush and engine wear; cooling fan keeps 0.78 baseline airflow
        // and road speed adds ram air; heat has 3.5s thermal inertia. Fresh cars stabilize
        // around heat 0.50-0.75 (no derate). Above heat 0.85 output derates linearly up to
        // 35% at heat 1.30; easing off throttle cools engine back below threshold (~2.5-4s).
        val heatDerate = if (state == State.PLAYING) {
            val crushF = c.crush["F"] ?: 0.0
            // Radiator fan keeps strong baseline flow (0.78) at standstill; speed adds ram air.
            // Cooling depends on physical radiator crush (nose crumple), NOT also c.engine
            // mechanical wear (which already derates power via (1 - .37*engine) — no double penalty).
            val coolEff = max(.30, 1.0 - .66 * IronYardMath.clip(crushF / 16.0, 0.0, 1.0))
            val flow = .78 + .22 * IronYardMath.clip(abs(forward) / 650.0, 0.0, 1.0)
            val blowerTornForHeat = (c.parts["mod_boost"] ?: c.parts["boost"])?.free == true
            val load = when {
                c.boost -> if (blowerTornForHeat) 1.25 else .95
                ac > .1 -> .62
                ac < -.1 -> .45
                else -> .14
            }
            val heatEq = .15 + load / (1.75 * coolEff * flow)
            c.heat = IronYardMath.clip(c.heat + (heatEq - c.heat) * (h / 3.5), .15, 1.5)
            IronYardMath.clip((c.heat - .85) / .45, 0.0, 1.0) * .35
        } else 0.0
        val heatFactor = 1.0 - heatDerate
        // Fuel tank leak fire (PLAYING): a breached tank leaks and burns finite fuel
        // (~0.065/s -> ~15.4s from full tank, 4 HP/s fire damage) then burns out and stops.
        // Remaining fuel pressure also trims engine feed slightly as tank empties. Fresh
        // tanks (tankFuel == 1, integrity 1) have zero effect on speed, power or HP.
        val tankBreached = c.tankIntegrity < .35
        val fuelLeakActive = state == State.PLAYING && c.hp > 0 && tankBreached && c.tankFuel > 0.0
        val fuelFactor = when {
            fuelLeakActive -> {
                c.tankFuel = max(0.0, c.tankFuel - .065 * h)
                val hpBeforeBurn = c.hp
                c.hp = max(0.0, c.hp - 4.0 * h)
                // Delayed fuel-fire knockout: credit the attacker who hit/ruptured this car
                // within last 20s of simulated time (once per life via HP>0 -> HP<=0 transition).
                if (hpBeforeBurn > 0.0 && c.hp <= 0.0 && c.lastAttackerIdx >= 0 &&
                    c.lastAttackerIdx < cars.size && cars[c.lastAttackerIdx] !== c &&
                    time - c.lastAttackTime in 0.0..20.0
                ) {
                    creditBurnKo(cars[c.lastAttackerIdx], c)
                }
                if (!dry && time - (c.spark?.t ?: -10.0) > .22) {
                    val rx = -s; val rz = -b
                    c.spark = IronYardCar.Spark(c.x + rx * c.l * .78, c.z + rz * c.l * .78, time, .7, rx, rz, 0.0, false, true)
                }
                1.0 - .15 * (1.0 - c.tankFuel)
            }
            state == State.PLAYING && tankBreached && c.tankFuel <= 0.0 -> .85
            else -> 1.0
        }
        val speed = c.power * (1 - .085 * (flatF + flatR)) * (1 - motorLoss) *
            (if (c.boost) (if (blowerDamaged) 1.0 + (setup.boost - 1.0) * .55 else setup.boost) else 1.0) * (.92 + .08 * c.hp / 100.0) * (1 - .37 * c.engine) *
            heatFactor * fuelFactor * (1 - .09 * (front + rear)) * (if (c.broken != null) .69 else 1.0)
        // A wreck (`hp <= 0`) cannot steer: bent-suspension steering pull must not
        // curve its path. Living cars keep steering input and damage-induced pull.
        // Suspension pull is noticeable (bent rim tugs the car to one side) but capped so a
        // single damaged wheel cannot lock the car into 25%-steer circles against a wall.
        steer = if (state == State.MENU || c.hp <= 0) 0.0 else
            steer * (1 - .38 * front) * (1 - .15 * flatF) + IronYardMath.clip(.036 * (FL - FR) + .016 * (BL - BR) + .03 * pull, -.09, .09)
        val speedRatio = IronYardMath.clip(abs(forward) / 900.0, 0.0, 1.4)
        // Rear-wing downforce (PLAYING): aerodynamic normal load scales with v^2 and exists
        // only while the wing is mounted (not free/off). It presses the rear tires into
        // asphalt (lateral grip and mu*N ceiling) and adds weathervane yaw damping at speed.
        val wingDownforce = if (state == State.PLAYING) wing * speedRatio * speedRatio else 0.0
        val sideSpeed = c.vx * b - c.vz * s
        val oil = props.slickAt(c.x, c.z)
        // Distributed oil sampling (PLAYING): front/rear axle and left/right side points
        // instead of a single center probe. Full-slick coverage gives oilF=oilR=oil=1 and
        // symmetric oilL=oilR so uniform-slick contracts stay byte-identical.
        val oilF: Double
        val oilR: Double
        val oilSideL: Double
        val oilSideR: Double
        if (state == State.PLAYING) {
            val fx = c.l * .28
            val oxF = c.w * .55
            val oxSide = c.w * .62
            fun sample(lx: Double, lz: Double): Double =
                props.slickSmoothAt(c.x + b * lx + s * lz, c.z - s * lx + b * lz)
            oilF = .5 * (sample(oxF, fx) + sample(-oxF, fx))
            oilR = .5 * (sample(oxF, -fx) + sample(-oxF, -fx))
            oilSideL = sample(oxSide, 0.0)
            oilSideR = sample(-oxSide, 0.0)
        } else {
            oilF = oil; oilR = oil; oilSideL = oil; oilSideR = oil
        }
        val oilCenterSmooth = if (state == State.PLAYING) props.slickSmoothAt(c.x, c.z) else oil
        val oilGripAvg = if (state == State.PLAYING) .4 * oilF + .4 * oilR + .2 * oilCenterSmooth else oil
        // Driven-axle oil load by drivetrain layout: RWD weights rear oil 0.72, FWD weights
        // front oil 0.72 (front-driven wheels spin on front slick!), AWD shares both 0.5 and
        // suffers a gentler 0.36 traction loss (four tires dig through oil). RWD unchanged.
        val oilDriveLoad = when (driveLayout) {
            IronYardData.DriveLayout.RWD -> IronYardMath.clip(.72 * oilR + .28 * oilF, 0.0, 1.0)
            IronYardData.DriveLayout.FWD -> IronYardMath.clip(.72 * oilF + .28 * oilR, 0.0, 1.0)
            IronYardData.DriveLayout.AWD -> IronYardMath.clip(.5 * (oilR + oilF), 0.0, 1.0)
        }
        val tractionOilFactor = if (state == State.PLAYING)
            1.0 - (if (driveLayout == IronYardData.DriveLayout.AWD) .36 else .45) * oilDriveLoad else 1.0
        val grip = setup.grip * (1 - .47 * oilGripAvg) * (1 - .19 * flatR - .055 * flatF) *
            (1 + .19 * wing * speedRatio) * (1 - .46 * rear) * (if (c.broken != null) .74 else 1.0)
        // Trail-braking load transfer (PLAYING): holding S while turning loads the front
        // tires, adding front-end bite during the rolling brake phase (forward > 120) so
        // the nose turns into the apex instead of plowing straight. Straight-line S brake
        // and W cornering formulas are unchanged.
        val trailFactor = if (state == State.PLAYING && !brake && ac < 0.0 && forward > 120.0 && abs(steer) > .05) 1.32 else 1.0
        // Left-foot braking front load transfer (PLAYING): partial brake with throttle still
        // pressed loads front outside tire for turn-in bite (rally/derby pivot technique)
        // without full lift-off. Active only with steering and forward speed > 80.
        val leftFootTurnFactor = if (leftFoot && abs(steer) > .05 && forward > 80.0) 1.20 else 1.0
        // Bicycle-model wheelbase geometry (PLAYING): yaw rate from a given steering angle
        // scales as v/L_wheelbase, so long-wheelbase hearses/trucks arc wider while short
        // hot-hatches pivot tighter. MENU crash-lab steering rate calibration unchanged.
        val wheelbase = c.parts["wheelFL"]?.let { abs(it.pz) * 2.0 } ?: (c.l * 1.2)
        val wbFactor = if (state == State.PLAYING) IronYardMath.clip(138.0 / max(60.0, wheelbase), .84, 1.22) else 1.0
        // Tire friction circle (PLAYING): driven wheels spend part of their grip budget on
        // longitudinal thrust at full throttle, leaving slightly less lateral bite. Lifting
        // throttle mid-turn restores lateral grip (lift-off tuck-in). Identical throttle
        // level scales all setups equally so suspension tuning comparisons are preserved.
        val throttleLoad = if (state == State.PLAYING && c.hp > 0 && c.hop <= 2) IronYardMath.clip(ac, 0.0, 1.0) else 0.0
        val frictionCircleTurn = 1.0 - .12 * throttleLoad
        val turnRate = (if (brake) 3.48 else 2.48) * trailFactor * leftFootTurnFactor * wbFactor * frictionCircleTurn * (1 - .22 * speedRatio) * (1 - .13 * (c.m - 1)) * (1 - .21 * front)
        val old = forward
        c.steering = IronYardMath.mix(c.steering, steer, min(1.0, h * (12 - 3 * speedRatio)))
        val drift: Double
        if (state == State.MENU) {
            if (impactTime >= 0) forward *= exp(-1.55 * h)
            drift = sideSpeed * exp(-(if (brake) 1.08 else 5.8 * grip) * (if (c.hop > 2) .3 else 1.0) * h)
        } else {
            val dead = c.hp <= 0
            val stopping = ac * forward < 0 && abs(forward) > 8
            val handbrake = brake && !dead && c.hop <= 2
            val air = if (c.hop > 2) .25 else 1.0
            val rev = if (ac < 0) min(445.0, speed * .57) else speed
            val rate = if (c.boost) 1.97 else 1.25
            // Engine power accelerates remaining hull mass; Coulomb tire braking
            // (`stopping`) cancels mass out (mu*m*g / m) and therefore does not scale.
            val massRatio = if (state == State.PLAYING) IronYardMath.clip(c.fullMass / max(.5, c.m), 1.0, 1.18) else 1.0
            // Handbrake locks rear axle only: bounded Coulomb friction force (1260 at grip 1,
            // weaker than 4-wheel S=1450), linear decel with clean stop instead of exponential
            // tail. S+Space shares the tire friction circle (never exceeds S alone). Holding
            // W against handbrake lets engine fight locked rear wheels (drift launch).
            // Coulomb rear-brake force proportional to surface tire friction: dry grip=1
            // gives unchanged 1260, low-grip oil/ice genuinely weakens handbrake bite.
            // Brake rotor thermal mass and fade (PLAYING): discs have real thermal inertia
            // (~7s core time constant), so heat is NOT shed during the 1-2s acceleration
            // between braking zones. Dissipation flux scales with speed (P ~ F*v); slow
            // convective cooling keeps a single cold stop below fade onset 0.35 (baseline
            // unchanged), while repeated braking stabs (and especially throttle+handbrake
            // drag, which keeps feeding engine power into locked drums) push rotor heat past
            // 0.35 into genuine service-brake fade. MENU neither heats nor fades.
            if (state == State.PLAYING) {
                // Throttle fighting handbrake (W + Space drag / brake boosting) feeds engine
                // power continuously into rear drums even after speed stabilizes (heat not
                // bounded by one-shot kinetic energy 1/2 m v^2), so it fades much faster
                // than a normal single S stop. Ordinary S heat flux is unchanged (1.08).
                val dragMul = if (brake && ac > 0.0) 2.2 else 1.0
                val brakeHeatIn = 1.08 * dragMul * brakeGripDemand * IronYardMath.clip(abs(forward) / 900.0, 0.0, 1.4)
                val brakeCoolRate = .14 + .06 * IronYardMath.clip(abs(forward) / 900.0, 0.0, 1.3)
                c.brakeHeat = IronYardMath.clip(c.brakeHeat + (brakeHeatIn - c.brakeHeat * brakeCoolRate) * h, 0.0, 1.2)
            }
            val brakeFade = if (state == State.PLAYING)
                IronYardMath.clip((c.brakeHeat - .35) / .65, 0.0, 1.0) * .45 else 0.0
            // Mechanical handbrake drums keep full baseline bite (no longitudinal fade on
            // handbrake): heat from handbrake+throttle drag warms rotors, and that heat
            // reduces the hydraulic service brake S force (brakeFade), never handbrake bite.
            val hbForce = 1260.0 * (.45 + .55 * grip)
            // Longitudinal traction limit (PLAYING): driven wheels spin first on oil via
            // layout-specific oilDriveLoad and tractionOilFactor computed above.
            var accel = when {
                stopping -> ac * 1450 * grip * (1.0 - brakeFade)
                leftFoot -> -1450.0 * .85 * grip * (1.0 - brakeFade) +
                    ac * rev * rate * setup.thrust * massRatio * heatFactor * fuelFactor * tractionOilFactor * rearTractionFactor * .5
                handbrake && ac <= 0.0 -> if (abs(forward) > 0.0) -sign(forward) * hbForce else 0.0
                handbrake -> ac * rev * rate * setup.thrust * massRatio * heatFactor * fuelFactor * tractionOilFactor * rearTractionFactor - hbForce * .85
                else -> ac * rev * rate * setup.thrust * massRatio * heatFactor * fuelFactor * tractionOilFactor * rearTractionFactor * (1 - .13 * min(1.0, abs(sideSpeed) / 290.0))
            }
            // Rolling resistance: a wreck on its wheels rolls freely instead of
            // braking harder than a live car's engine braking (`0.86` vs old `2.1`).
            if (ac == 0.0 && !handbrake) accel = -forward * (if (!dead) .86 else .22)
            else if (!stopping && !handbrake && !leftFoot && !airborne) accel -= forward * 1.25 * setup.thrust
            // Ballistic flight (PLAYING airborne): horizontal velocity is conserved in
            // world frame (no engine push through air, no wheel brake or rolling drag).
            var nextForward = if (airborne) forward else forward + accel * h * air
            if (ac == 0.0 && !handbrake && !airborne) {
                // Coulomb rolling/standing floor brings slow vehicles to an exact stop
                // without exponential tail creep. Flat tire sidewalls scrubbing asphalt
                // add real rolling resistance (~105 u/s^2 per flat tire), and a torn-off
                // wheel drags a steel rim on concrete (+140 u/s^2). Fresh tires add zero.
                val flatSum = flatF + flatR
                val flatDrag = if (state == State.PLAYING) 105.0 * flatSum + (if (c.broken != null) 140.0 else 0.0) else 0.0
                val coulomb = ((if (!dead) 24.0 else 95.0) + flatDrag) * h * air
                val drop = min(abs(nextForward), coulomb)
                nextForward = if (nextForward >= 0.0) nextForward - drop else nextForward + drop
            }
            if (!airborne && (stopping || leftFoot || (handbrake && ac <= 0.0)) && forward != 0.0 &&
                (nextForward > 0.0) != (forward > 0.0)
            ) nextForward = 0.0
            forward = nextForward
            if (abs(forward) < 1.2 && ac == 0.0 && !airborne) forward = 0.0
            if (!airborne) forward = IronYardMath.clip(forward, min(-445.0, old + 640 * h), max(speed, old - 640 * h))
            if (brake && state != State.PLAYING) forward *= exp(-2.1 * h)

            // Lateral friction: exponential tire grip for ordinary slip, capped at a
            // Coulomb sliding-deceleration ceiling so violent side impacts skid
            // across the arena instead of losing ~95% lateral speed in 0.5s. Wrecks
            // slide on unsteered tires without active cornering grip. Handbrake loosens
            // rear lateral bite (still much higher than 1.08 so hull rotates instead of
            // skating sideways like on ice).
            val latAir = if (c.hop > 2) .3 else 1.0
            val frictionCircleLat = if (state == State.PLAYING) (1.0 - .09 * throttleLoad) else 1.0
            // Braking unloads rear axle: flattened rear tires lose lateral grip faster
            // during hard braking than on dry coasting. Healthy rear (flatR=0) -> 1.0 exact.
            val rearBrakeSlipFactor = if (state == State.PLAYING && !dead)
                1.0 - min(.24, flatR * .10) * brakeGripDemand else 1.0
            // Damper saturation recovery after hard landing (PLAYING): for 0.4s after a
            // heavy touchdown shocks are near bottom-out, softening lateral bite by up to
            // 30% with linear recovery to full grip as landRecover counts down to zero.
            val landShockFactor = if (state == State.PLAYING && c.landRecover > 0.0)
                1.0 - .30 * c.landShock * (c.landRecover / .40) else 1.0
            val latRate = (if (dead) 1.5 else if (brake) (if (state == State.PLAYING) 2.3 * grip else 1.08) else (5.8 * grip) * frictionCircleLat) * latAir *
                (if (state == State.PLAYING && !dead && (abs(steer) < .05 || brake)) 1.0 + .28 * wingDownforce else 1.0) * rearBrakeSlipFactor * landShockFactor
            // Friction ceiling mu*N also drops on spilled oil so oil slicks genuinely
            // lengthen sideways slides instead of being masked by the dry-asphalt cap.
            // Rear wing downforce adds normal load during an unsteered slide / handbrake
            // drift (tail recovery), without inflating front-tire bite in steered corners.
            val unsteeredSlide = state == State.PLAYING && !dead && (abs(steer) < .05 || brake)
            val maxDecel = if (dead) 380.0 else (980.0 + if (unsteeredSlide) 600.0 * wingDownforce else 0.0) * (1.0 - .55 * oil)
            val expDrop = abs(sideSpeed) * (1.0 - exp(-latRate * h))
            val latDrop = min(expDrop, maxDecel * h * latAir)
            // Airborne lateral slip is untouched by ground tires: recomposing (forward,
            // sideSpeed) into old basis (s, b) preserves exact world (vx, vz) vector.
            drift = if (airborne) sideSpeed else if (sideSpeed >= 0.0) max(0.0, sideSpeed - latDrop) else min(0.0, sideSpeed + latDrop)
        }
        c.skid = state == State.PLAYING && c.hop < 1 &&
            (if (c.hp > 0) abs(drift) > 118 || (brake && abs(forward) > 95) || (ac * old < 0 && abs(old) > 295) ||
                (ac > .5 && oilDriveLoad > .45) || (ac > .5 && driveWearLoad > .62)
            else abs(drift) > 95)
        c.braking = state == State.PLAYING && (brake || leftFoot || (ac < 0.0 && forward > 10.0))
        c.reversing = state == State.PLAYING && forward < -10.0
        c.load = IronYardMath.mix(c.load, IronYardMath.clip((forward - old) / h / 1200.0, -1.0, 1.0), min(1.0, 14 * h))
        c.lastAc = if (state == State.PLAYING) ac else 0.0
        c.vx = forward * s + drift * b
        c.vz = forward * b - drift * s
        val braced = state == State.PLAYING && !airborne && ac != 0.0 && abs(forward) < 120 && hypot(c.x, c.z) > 978 &&
            (c.x * s + c.z * b) * ac > 620
        val assist = if (braced) c.steering * sign(ac) * .92 * (1 - abs(forward) / 120.0) else 0.0
        c.x += h * c.vx
        c.z += h * c.vz
        // Grip scales cornering bite symmetrically around stock grip=1.0 (factor 1.0 at stock):
        // softer setups turn in lazier, stiffer sport setups bite harder, oil reduces steering
        // authority too. MENU crash lab steering factor stays 1.0.
        val turnGripFactor = if (state == State.PLAYING) 0.75 + 0.25 * IronYardMath.clip(grip, 0.45, 1.35) else 1.0
        // Front oil plows straight (understeer), rear oil swings tail out (oversteer);
        // oil on one side pulls chassis toward the low-grip side while moving.
        val axleOilSteerFactor = if (state == State.PLAYING)
            IronYardMath.clip(1.0 + .45 * (oilR - oilF), .65, 1.4) else 1.0
        val oilYawPull = if (state == State.PLAYING)
            (oilSideL - oilSideR) * 1.5 * IronYardMath.clip(forward / 350.0, -1.0, 1.0) else 0.0
        // Asymmetric rear drive traction (PLAYING): when one rear tire is much flatter /
        // more worn than the other, its weaker tractive push tugs the tail under throttle
        // toward the weaker side (same sign convention as oilYawPull). Zero at equal tires.
        val rearDiffTire = (1.0 - (c.tires["BL"] ?: 1.0)) - (1.0 - (c.tires["BR"] ?: 1.0))
        val frontDiffTire = (1.0 - (c.tires["FL"] ?: 1.0)) - (1.0 - (c.tires["FR"] ?: 1.0))
        val tractionDiff = when (driveLayout) {
            IronYardData.DriveLayout.RWD -> rearDiffTire
            IronYardData.DriveLayout.FWD -> frontDiffTire
            IronYardData.DriveLayout.AWD -> .5 * (rearDiffTire + frontDiffTire)
        }
        val driveTractionPull = if (state == State.PLAYING && c.hp > 0 && ac > 0.0 && c.hop <= 2.0 && !brake)
            tractionDiff *
                .85 * IronYardMath.clip(forward / 350.0, -1.0, 1.0) * IronYardMath.clip(ac, 0.0, 1.0) *
                (if (c.boost) 1.3 else 1.0) else 0.0
        // Braking grip imbalance pull (PLAYING): under braking the wheel side with higher
        // tire grip (higher pressure/carcass) decelerates harder and pulls the nose toward
        // itself (opposite to drive traction tug). Front axle carries ~70% brake bias,
        // rear ~30%. Uniform tires give exactly 0 -> straight S yaw stays exact 0.
        val brakePullYaw = if (brakeGripDemand > 0.0)
            (.7 * ((c.tires["FL"] ?: 1.0) - (c.tires["FR"] ?: 1.0)) + .3 * ((c.tires["BL"] ?: 1.0) - (c.tires["BR"] ?: 1.0))) *
                1.05 * brakeGripDemand * IronYardMath.clip(forward / 380.0, -1.0, 1.0) else 0.0
        // PLAYING airborne steering has zero tire authority (heading keeps ballistic
        // direction plus residual impact spin c.turn only); MENU keeps .28 factor.
        val steerAirFactor = if (state == State.PLAYING) (if (c.hop > 2.0) 0.0 else 1.0) else (if (c.hop > 2.0) .28 else 1.0)
        c.yaw += h * (assist + c.turn + (c.steering * turnRate * IronYardMath.clip(forward / 190.0, -1.0, 1.0) * turnGripFactor * axleOilSteerFactor + oilYawPull) * steerAirFactor + driveTractionPull + brakePullYaw)
        // Tire-scrub yaw resistance in PLAYING: physical tire scrub against spinning the
        // chassis is a bounded Coulomb friction moment (nearly constant angular decel),
        // not pure viscous drag. Old viscous-only damping (~7/s) killed impact spin in
        // ~0.1s so a 65 km/h rear-quarter T-bone barely rotated the car 45 deg. With
        // viscK~1.2 and coulombA~3.4, light rubs unwind in ~0.17s (<3 deg), while a hard
        // T-bone (`turn` ~4.5 rad/s) spins the hull ~85-90 deg and stops cleanly within
        // ~0.8s. Oil (lower grip) and rear suspension wear (rear) reduce scrub torque;
        // airborne wheels barely touch asphalt. MENU keeps lab damping unchanged.
        if (state == State.PLAYING) {
            val scrubAir = if (c.hop > 2) .2 else 1.0
            val viscK = (1.2 + .35 * (grip - 1.0) + 1.05 * wingDownforce).coerceAtLeast(.7) * (if (c.hop > 2) .5 else 1.0)
            val coulombA = (3.4 * (.7 + .3 * IronYardMath.clip(grip, .4, 1.4)) - rear * 1.1).coerceAtLeast(1.4) * scrubAir
            val w1 = c.turn * exp(-viscK * h)
            val drop = coulombA * h
            c.turn = if (abs(w1) <= drop) 0.0 else w1 - sign(w1) * drop
        } else {
            val turnDamp = 2.2 + grip * .48 - rear * 1.1
            c.turn *= exp(-turnDamp * h)
        }
        val spring = setup.spring
        val broken = c.broken
        val playChassis = state == State.PLAYING
        // Lateral G from actual cornering (centripetal accel ~ forward * actualYawRate)
        // rather than steering angle alone (on oil/slide steering can be big with low turn rate).
        val actualYawRate = (c.yaw - yawAtStart) / max(1e-5, h)
        val latG = IronYardMath.clip(forward * actualYawRate / 1400.0, -2.5, 2.5)
        val cgRoll = IronYardCar.cgTrackFactor(c)
        val corneringSag = if (playChassis)
            (c.steering * speedRatio * (3.4 - 1.75 * spring) * .35 + latG * (4.4 - 1.8 * spring) * cgRoll)
        else c.steering * speedRatio * (3.4 - 1.75 * spring)
        // Damaged struts lose spring height: residual static sag of body toward collapsed
        // corners even when parked (PLAYING). Positive roll = lean right (left struts down
        // give negative roll), positive pitch = nose down (front struts down give positive
        // pitch). MENU crash lab reference posture unchanged.
        val strutRollSag = if (playChassis)
            IronYardMath.clip(((FR + BR) - (FL + BL)) * 1.65, -5.5, 5.5) else 0.0
        val strutPitchSag = if (playChassis)
            IronYardMath.clip(((FL + FR) - (BL + BR)) * 1.15, -4.2, 4.2) else 0.0
        val sag = IronYardMath.clip(-pull * 1.45, -2.5, 2.5) + strutRollSag +
            (if (broken != null) (if (broken[1] == 'L') -1.6 else 1.6) else 0.0) + corneringSag
        val lean = .85 * (flatF - flatR) +
            (if (broken != null) (if (broken[0] == 'F') .8 else -.8) else 0.0) -
            c.load * (if (playChassis) (3.5 - 1.4 * spring) else (2.3 - 1.05 * spring)) -
            (if (playChassis) 1.05 * wingDownforce else 0.0) + strutPitchSag
        // Body roll/pitch springs: moderate underdamped suspension feel in PLAYING so hits and
        // weight transfer visibly rock the chassis; MENU crash-lab spring model unchanged.
        val rollK = if (playChassis) (50.0 + 42.0 * spring) else (78.0 + 64.0 * spring)
        val rollC = if (playChassis) (6.0 + 4.2 * spring) else (8.0 + 6.0 * spring)
        val pitchK = if (playChassis) (44.0 + 34.0 * spring) else (64.0 + 48.0 * spring)
        val pitchC = if (playChassis) (5.8 + 3.8 * spring) else (7.0 + 4.0 * spring)
        c.rollV += h * (-rollK * (c.roll - sag) - rollC * c.rollV)
        c.pitchV += h * (-pitchK * (c.pitch - lean) - pitchC * c.pitchV)
        c.roll = IronYardMath.clip(c.roll + h * c.rollV, if (playChassis) -13.0 else -6.0, if (playChassis) 13.0 else 6.0)
        c.pitch = IronYardMath.clip(c.pitch + h * c.pitchV, if (playChassis) -9.0 else -4.0, if (playChassis) 9.0 else 4.0)
        c.up -= 670 * h
        c.hop += c.up * h
        if (c.hop < 0) {
            c.hop = 0.0
            if (playChassis) {
                // Touchdown: shock absorbers dissipate most vertical energy (rebound .14, not
                // pogo-stick .23), and residual landing load compresses springs and stresses
                // tires with distribution weighted by nose-down pitch and body roll attitude.
                val impactV = max(0.0, -c.up)
                c.up = if (impactV < 45.0) 0.0 else impactV * .14
                // Hard touchdown (PLAYING, impactV > 140 u/s): tires scrub asphalt on the
                // impact load spike (2-7% horizontal speed loss scaling with vertical
                // speed) and shocks enter a 0.4s saturation recovery window. Gentle drops
                // below 140 touch down with zero horizontal scrub. MENU lab unchanged.
                if (impactV > 140.0) {
                    c.landShock = IronYardMath.clip((impactV - 140.0) / 200.0, 0.0, 1.0)
                    c.landRecover = .40
                    val scrub = .02 + .05 * c.landShock
                    c.vx *= (1.0 - scrub)
                    c.vz *= (1.0 - scrub)
                }
                if (impactV > 185.0) {
                    val baseLoad = (impactV - 185.0) * .0014
                    val nose = IronYardMath.clip(c.pitch / 8.0, -.45, .45)
                    val tilt = IronYardMath.clip(c.roll / 10.0, -.4, .4)
                    val fShare = 1.0 + nose
                    val rShare = 1.0 - nose
                    val lShare = 1.0 - tilt
                    val rLShare = 1.0 + tilt
                    c.susp["FL"] = min(2.5, (c.susp["FL"] ?: 0.0) + baseLoad * fShare * lShare)
                    c.susp["FR"] = min(2.5, (c.susp["FR"] ?: 0.0) + baseLoad * fShare * rLShare)
                    c.susp["BL"] = min(2.5, (c.susp["BL"] ?: 0.0) + baseLoad * rShare * lShare)
                    c.susp["BR"] = min(2.5, (c.susp["BR"] ?: 0.0) + baseLoad * rShare * rLShare)
                    if (impactV > 330.0) {
                        val wear = (impactV - 330.0) * .00025 * (1.0 - .35 * setup.tire)
                        for (k in TIRE_KEYS) {
                            val tVal = c.tires[k] ?: 1.0
                            if (tVal > 0.0) c.tires[k] = max(.0, tVal - wear)
                        }
                    }
                    c.pitchV = IronYardMath.clip(c.pitchV - impactV * .05, -95.0, 95.0)
                    c.rollV = IronYardMath.clip(c.rollV - c.roll * impactV * .12, -145.0, 145.0)
                }
            } else {
                c.up = if (c.up < -35) -c.up * .23 else 0.0
            }
        }
        // Unloaded rear wheels spin up under throttle in mid-air (visual wheel rotation);
        // ground speed term unchanged on asphalt.
        c.spin += (forward / c.r + (if (airborne && c.hp > 0) ac * 60.0 else 0.0)) * h
        for (p in c.parts.values) {
            val a = p.hinge ?: continue
            if (p.free) continue
            val wind = IronYardMath.clip(abs(forward) / 800.0, 0.0, 1.0)
            val flutter = wind * (if (p.key == "hood") 6.0 else if (p.key.startsWith("door")) 3.0 else 1.2) * sin(time * 9 + c.i)
            a.v += h * ((a.goal + flutter - a.a) * 90 - a.v * (5.4 + c.setup.spring * 2))
            a.a = IronYardMath.clip(a.a + a.v * h, 0.0, 44.0)
        }
    }

    // -------------------------------------------------------------- collisions

    fun outline(c: IronYardCar): List<DoubleArray> {
        val s = sin(c.yaw)
        val b = cos(c.yaw)
        val v = ArrayList<DoubleArray>(8)
        // PLAYING side-profile narrowing: battered flank (accumulated side zone damage)
        // and ejected door recess physical side hull inward on that side only. Shift is
        // moderate (<= ~5.5u of ~47u half-width) and uniform along each flank's points so
        // chamfered 8-gon stays convex for SAT. MENU keeps fixed outer hull calibration.
        val doorL = c.parts["doorL"]
        val doorR = c.parts["doorR"]
        val insetL = if (state == State.PLAYING)
            IronYardMath.clip(((c.damage["L"] ?: 0.0) - .5) * 1.1, 0.0, 3.2) + (if (doorL?.free == true) 2.2 else 0.0) else 0.0
        val insetR = if (state == State.PLAYING)
            IronYardMath.clip(((c.damage["R"] ?: 0.0) - .5) * 1.1, 0.0, 3.2) + (if (doorR?.free == true) 2.2 else 0.0) else 0.0
        for (end in listOf("F", "B")) {
            val dir = if (end == "F") 1.0 else -1.0
            val key = if (dir > 0) "ram" else "tail"
            val bar = c.parts["mod_$key"] ?: c.parts[key]
            val ext = if (bar?.free == true) -2.0 else if (c.cfg[if (dir > 0) 1 else 2] >= 6) 12.0 else 8.0
            val nose = c.l + ext - (c.crush[end] ?: 0.0)
            for (sign in listOf(dir, -dir)) {
                val k = end + (if (sign > 0) "L" else "R")
                val fold = c.crush[k] ?: 0.0
                val depth = min(nose - 2.0, c.l + ext - 2.0 - fold)
                val sideIn = if (sign > 0) insetL else insetR
                val w = c.w + 2.0 - (if (c.broken == k) 3.0 else 0.0) - sideIn
                val corner = doubleArrayOf(sign * w, dir * (depth - 9.0 - fold * .38))
                val face = doubleArrayOf(sign * (w - 8.0 - fold * .22), dir * depth)
                val pts = if (sign == dir) listOf(corner, face) else listOf(face, corner)
                for (pt in pts) v += doubleArrayOf(pt[0] * b + pt[1] * s, pt[1] * b - pt[0] * s)
            }
        }
        return v
    }

    fun overlap(c: IronYardCar, q: IronYardCar): Overlap? {
        val X = q.x - c.x
        val Z = q.z - c.z
        val a = c.hull
        val b = q.hull
        var best = Double.POSITIVE_INFINITY
        var nx = 0.0
        var nz = 0.0
        var along = 0.0
        for (poly in listOf(a, b)) {
            for (i in 0 until 8) {
                val p = poly[i]
                val r = poly[(i + 1) % 8]
                val dx = r[0] - p[0]
                val dz = r[1] - p[1]
                val l = hypot(dx, dz)
                if (l < .01) continue
                var u = dz / l
                var vv = -dx / l
                if (X * u + Z * vv < 0) {
                    u = -u
                    vv = -vv
                }
                var hi = Double.NEGATIVE_INFINITY
                var lo = Double.POSITIVE_INFINITY
                for (k in 0 until 8) {
                    hi = max(hi, a[k][0] * u + a[k][1] * vv)
                    lo = min(lo, b[k][0] * u + b[k][1] * vv)
                }
                val depth = hi - lo - X * u - Z * vv
                if (depth <= 0) return null
                if (depth < best) {
                    best = depth
                    nx = u
                    nz = vv
                    along = hi - depth * .5
                }
            }
        }
        fun span(h: List<DoubleArray>, sgn: Double): DoubleArray {
            var m = Double.NEGATIVE_INFINITY
            for (pt in h) m = max(m, sgn * (pt[0] * nx + pt[1] * nz))
            var start = Double.POSITIVE_INFINITY
            var end = Double.NEGATIVE_INFINITY
            for (pt in h) {
                if (m - sgn * (pt[0] * nx + pt[1] * nz) < 1.4) {
                    val t = pt[0] * nz - pt[1] * nx
                    start = min(start, t)
                    end = max(end, t)
                }
            }
            return doubleArrayOf(start, end)
        }
        val A = span(a, 1.0)
        val B = span(b, -1.0)
        val offset = X * nz - Z * nx
        val t = (max(A[0], offset + B[0]) + min(A[1], offset + B[1])) * .5
        return Overlap(best, nx, nz, c.x + nx * along + nz * t, c.z + nz * along - nx * t)
    }

    /**
     * Circular arena boundary test at radius 1148 over `c.hull` (already rotated by yaw).
     * Returns `[nx, nz, contactX, contactZ, penetration]` with outward normal or null.
     */
    private fun arenaWallContact(c: IronYardCar): DoubleArray? {
        var far = 1148.0
        for (pt in c.hull) far = max(far, hypot(c.x + pt[0], c.z + pt[1]))
        if (far <= 1148.0) return null
        var x = 0.0
        var z = 0.0
        var num = 0
        for (pt in c.hull) {
            if (hypot(c.x + pt[0], c.z + pt[1]) > far - 1.2) {
                x += c.x + pt[0]
                z += c.z + pt[1]
                num++
            }
        }
        x /= num
        z /= num
        val r = hypot(x, z)
        return doubleArrayOf(x / r, z / r, x, z, far - 1148.0)
    }

    fun solve(h: Double) {
        time += h
        val active = cars.filter { it.active }
        for (c in active) {
            if (state == State.PLAYING) refreshLiveMass(c)
            drive(c, h)
            c.hull = outline(c)
        }

        for (a in active.indices) {
            val c = active[a]
            val wc = arenaWallContact(c)
            if (wc != null) {
                // Normal velocity into the barrier at contact point before impulse:
                // chord geometry on a circular ring makes even a shallow boosted graze
                // reach ~245 u/s locally, while a real perpendicular slam is ~650+ u/s.
                // Threshold 360 keeps nitro on scrapes and cuts it on genuine wall slams.
                val wallNormalV = c.vx * wc[0] + c.vz * wc[1]
                c.x -= wc[0] * wc[4]
                c.z -= wc[1] * wc[4]
                contact(c, null, wc[0], wc[1], wc[2], wc[3])
                if (state == State.PLAYING && c.boost && wallNormalV > 360.0) {
                    c.boost = false
                    c.rearm = .52
                }
            }
            for (j in a + 1 until active.size) {
                val q = active[j]
                if (hypot(q.x - c.x, q.z - c.z) > c.l + q.l + 56) continue
                val collision = overlap(c, q) ?: continue
                val k = q.m / (c.m + q.m)
                c.x -= collision.nx * collision.best * k
                c.z -= collision.nz * collision.best * k
                q.x += collision.nx * collision.best * (1 - k)
                q.z += collision.nz * collision.best * (1 - k)
                contact(c, q, collision.nx, collision.nz, collision.px, collision.pz, collision.best)
            }
        }

        for (pass in 0 until 2) {
            for (i in active.indices) {
                val a = active[i]
                for (j in i + 1 until active.size) {
                    val b = active[j]
                    if (hypot(a.x - b.x, a.z - b.z) > a.l + b.l + 56) continue
                    val o = overlap(a, b)
                    if (o == null || o.best < .25) continue
                    val f = b.m / (a.m + b.m)
                    val d = .8 * (o.best - .2)
                    a.x -= d * f * o.nx
                    a.z -= d * f * o.nz
                    b.x += d * (1 - f) * o.nx
                    b.z += d * (1 - f) * o.nz
                }
            }
        }
        // Car-car separation above can shove a car through the ring boundary; keep
        // hulls inside the arena after positional pushes (position-only containment).
        for (c in active) {
            val wc = arenaWallContact(c)
            if (wc != null) {
                c.x -= wc[0] * wc[4]
                c.z -= wc[1] * wc[4]
            }
        }

        // Snapshot iteration: an impact here can damage parts and eject NEW Loose pieces into
        // props.loose (eject()), which would throw ConcurrentModificationException on live list.
        for (f in props.loose.toList()) {
            f.age += h
            f.lock -= h
            if (f.lock <= 0.0 && f.y < 62.0) {
                for (v in active) {
                    // Only the donor car ignores its freshly ejected part briefly; other cars
                    // collide with ejected debris from its very first ticks.
                    if (v === f.car && f.age < .68) continue
                    val dx = f.x - v.x
                    val dz = f.z - v.z
                    val s = sin(v.yaw)
                    val b = cos(v.yaw)
                    val x = dx * b - dz * s
                    val z = dx * s + dz * b
                    val halfX = v.w + f.rad
                    val halfZ = v.l + f.rad
                    if (abs(x) > halfX || abs(z) > halfZ) continue

                    // Minimum-penetration normal so the part exits through the nearest face.
                    val penX = halfX - abs(x)
                    val penZ = halfZ - abs(z)
                    val sideFace = penX <= penZ
                    val pen = if (sideFace) penX else penZ
                    val signLocal = if (sideFace) (if (x >= 0.0) 1.0 else -1.0) else (if (z >= 0.0) 1.0 else -1.0)
                    val nx = if (sideFace) b * signLocal else s * signLocal
                    val nz = if (sideFace) -s * signLocal else b * signLocal

                    // Positional projection outside the hull before any impulse.
                    f.x += nx * (pen + .4)
                    f.z += nz * (pen + .4)

                    // Contact point on car box (closest local point to part) and car point velocity.
                    val qxLocal = IronYardMath.clip(x, -v.w, v.w)
                    val qzLocal = IronYardMath.clip(z, -v.l, v.l)
                    val cx = v.x + qxLocal * b + qzLocal * s
                    val cz = v.z + qzLocal * b - qxLocal * s
                    val rx = cx - v.x
                    val rz = cz - v.z
                    val vcx = v.vx + v.turn * rz
                    val vcz = v.vz - v.turn * rx
                    val relN = (vcx - f.vx) * nx + (vcz - f.vz) * nz
                    if (relN <= 0.0) {
                        f.lock = max(f.lock, .04)
                        continue
                    }

                    // Exact two-body impulse with car rotational inertia (linear momentum conserved).
                    val ml = f.mass
                    val mc = v.m
                    val inertiaInv = 3.0 / (mc * (v.w * v.w + v.l * v.l))
                    val lever = rz * nx - rx * nz
                    val restitution = if (f.tire) .42 else .32
                    val j = relN * (1.0 + restitution) / (1.0 / mc + 1.0 / ml + inertiaInv * lever * lever)
                    f.vx += nx * j / ml
                    f.vz += nz * j / ml
                    v.vx -= nx * j / mc
                    v.vz -= nz * j / mc
                    v.turn = IronYardMath.clip(v.turn - inertiaInv * lever * j, -4.7, 4.7)

                    f.vy = max(f.vy, min(210.0, 32.0 + (j / ml) * .12))
                    f.rest = 0
                    f.lock = .14
                    f.spin = (if (x > 0) 1.0 else -1.0) * 5.0
                    val carKick = j / mc
                    if (carKick > 12.0) {
                        v.spark = IronYardCar.Spark(cx, cz, time, IronYardMath.clip(carKick / 90.0, .12, .5))
                    }
                    // Driving over ground-level debris bumps the chassis and nearest strut.
                    // Tall loose tires jolt harder than flat panels; response scales with
                    // vehicle ground speed, never pushes horizontal velocities (two-body
                    // impulse above already conserved linear momentum). PLAYING only.
                    if (state == State.PLAYING && f.y < 38.0) {
                        val groundSpeed = hypot(v.vx, v.vz)
                        if (groundSpeed > 120.0) {
                            val obstacleScale = if (f.tire) 1.0 else if (f.panel) .42 else .62
                            val bump = IronYardMath.clip(groundSpeed / 850.0, 0.0, 1.3) * obstacleScale
                            val wheelKey = (if (z >= 0.0) "F" else "B") + (if (x >= 0.0) "L" else "R")
                            v.susp[wheelKey] = min(2.5, (v.susp[wheelKey] ?: 0.0) + .16 * bump)
                            v.up = max(v.up, 86.0 * bump)
                            v.pitchV = IronYardMath.clip(v.pitchV + (if (z >= 0.0) -1.0 else 1.0) * 26.0 * bump, -95.0, 95.0)
                            v.rollV = IronYardMath.clip(v.rollV + (if (x >= 0.0) -1.0 else 1.0) * 30.0 * bump, -145.0, 145.0)
                        }
                    }
                    // Damage scales with impulse actually imparted to the chassis (light shrapnel
                    // stays cosmetic; fast heavy tires/doors dent panels via hit()'s own gates).
                    val load = min(420.0, carKick * 3.4)
                    if (load >= 73.0 && v.hp > 0) {
                        hit(v, -nx, -nz, cx, cz, load, 0.0, carKick)
                    }
                    break
                }
            }
            if (f.rest != 0) continue
            f.vy -= 620 * h
            f.x += f.vx * h
            f.z += f.vz * h
            f.y += f.vy * h
            f.angle += f.spin * h
            val floor = if (f.tire) f.car.r else if (Regex("ram|tail|mask|spoiler|bar|boost").containsMatchIn(f.piece.key)) 7.0 else 4.0
            if (f.tire) {
                val speed = hypot(f.vx, f.vz)
                f.spinX += speed * h / f.car.r
                f.angle += IronYardMath.wrap(atan2(f.vx, f.vz) - f.angle) * min(1.0, h * 12)
                f.spin *= exp(-h * 5)
            }
            val dist = hypot(f.x, f.z)
            if (dist > 1125) {
                val nx = f.x / dist
                val nz = f.z / dist
                val imp = max(0.0, f.vx * nx + f.vz * nz) * 1.43
                f.x = nx * 1125
                f.z = nz * 1125
                f.vx -= nx * imp
                f.vz -= nz * imp
            }
            if (f.y < floor) {
                f.y = floor
                val bounce = f.vy < -35
                f.vy = if (bounce) -f.vy * (if (f.tire) .51 else .29) else 0.0
                val grip = if (f.tire) (if (bounce) .85 else exp(-1.05 * h)) else (if (bounce) .6 else exp(-5.5 * h))
                f.vx *= grip
                f.vz *= grip
                f.spin *= grip
                if (!bounce && hypot(f.vx, f.vz) < 8) f.rest = 1
            }
        }
        if (state == State.PLAYING) props.step(h, active)
    }

    // ------------------------------------------------------------- game update

    /** Advances the simulation by [dtRaw] seconds (frame rate independent). */
    fun advance(dtRaw: Double) {
        if (state != State.PLAYING && state != State.MENU) return
        val dt = IronYardMath.clip(dtRaw, 0.0, 0.05)
        if (state == State.MENU && mode == Mode.INSPECT) {
            angle += IronYardMath.wrap(goal - angle) * (1 - exp(-10 * dt))
            return
        }
        if (state == State.MENU && mode == Mode.SHOP) {
            view(dt)
            return
        }
        if (state == State.PLAYING && ready > 0) {
            ready = max(0.0, ready - dt)
            return
        }
        clock += dt
        val rem = slow / .072
        val scale = if (slow > 0) .23 + .77 * (1 - rem) * (1 - rem) else 1.0
        slow = max(0.0, slow - dt)
        acc += dt * (if (state == State.MENU && impactTime >= 0 && time - impactTime < .67) .3 else scale)
        while (acc >= 1.0 / 120.0) {
            solve(1.0 / 120.0)
            acc -= 1.0 / 120.0
        }
        if (state == State.MENU && time > 3.6) {
            mode = Mode.INSPECT
            reportTest(cars[sel])
            statusText = IronYardData.labelsHit.getOrElse(angleTestIndex) { IronYardData.labelsHit[0] } +
                " · Потери: " + cars[sel].loss +
                " · Осталось " + kotlin.math.ceil(cars[sel].hp).toInt() + "%"
            val g = when {
                angleTestIndex == 1 -> -2.4
                angleTestIndex < 2 -> .55
                angleTestIndex >= 6 -> if (angleTestIndex % 2 != 0) -2.3 else 2.3
                angleTestIndex % 2 != 0 -> -1.2
                else -> 1.2
            }
            goal = g
            angle = g
        }
        if (state == State.PLAYING) {
            val p = cars[sel]
            if (p.hp <= 0 || cars.count { it.hp > 0 } <= 1 || time >= 120) finish()
        }
    }

    // ---------------------------------------------------------- presentation/UI

    /** Direct port of `trace()`; writes brake-trail quads into [marks]. */
    fun trace() {
        if (time < nextMark || state != State.PLAYING || dry) return
        nextMark = time + .035
        for (c in cars) {
            if (!c.active || !c.skid) {
                c.prevT = null
                continue
            }
            val s = sin(c.yaw)
            val b = cos(c.yaw)
            val w = c.w - 5
            val a = axle(c)
            val pos = arrayOf(
                doubleArrayOf(c.x - w * b - a * s, c.z + w * s - a * b),
                doubleArrayOf(c.x + w * b - a * s, c.z - w * s - a * b),
            )
            val prev = c.prevT
            if (prev != null) {
                for (j in 0 until 2) {
                    if (c.broken == (if (j == 1) "BL" else "BR")) continue
                    val x = pos[j][0]
                    val z = pos[j][1]
                    val X = prev[j * 2]
                    val Z = prev[j * 2 + 1]
                    val l = hypot(X - x, Z - z)
                    if (l < 1 || l > 120) continue
                    val u = (Z - z) * 4 / l
                    val v = (x - X) * 4 / l
                    val y = markCursor * .00045
                    val base = markCursor * 12
                    marks[base] = (X - u).toFloat(); marks[base + 1] = y.toFloat(); marks[base + 2] = (Z - v).toFloat()
                    marks[base + 3] = (X + u).toFloat(); marks[base + 4] = y.toFloat(); marks[base + 5] = (Z + v).toFloat()
                    marks[base + 6] = (x + u).toFloat(); marks[base + 7] = y.toFloat(); marks[base + 8] = (z + v).toFloat()
                    marks[base + 9] = (x - u).toFloat(); marks[base + 10] = y.toFloat(); marks[base + 11] = (z - v).toFloat()
                    markCursor = (markCursor + 1) % MARK_SLOTS
                    marksDirty = true
                }
            }
            c.prevT = doubleArrayOf(pos[0][0], pos[0][1], pos[1][0], pos[1][1])
        }
    }

    private fun mountsText(c: IronYardCar): String =
        listOf("ram", "tail").mapIndexed { index, k ->
            val p = c.parts["mod_$k"] ?: c.parts[k]!!
            val m = p.mount
            (if (index == 1) "Зад" else "Перед") + " " + if (p.free) "отрыв" else {
                listOf(0, 1).joinToString(" / ") { idx ->
                    Math.round(100 * max(0.0, 1 - (m?.get(idx) ?: 0.0))).toString() + "%"
                }
            }
        }.joinToString(" · ")

    /** Direct port of `reportTest(c)`: fills the crash-lab readouts. */
    fun reportTest(c: IronYardCar) {
        labVisible = true
        strikeEnabled = c.hp > 0
        labInfo = "№ $round · " + (IronYardData.damageName[lastZone] ?: "Нет удара") + " · " +
            Math.round(peak * .072) + " км/ч по нормали"
        val keys = listOf("FL", "F", "FR", "L", "", "R", "BL", "B", "BR")
        val tags = listOf("ПЛ", "НОС", "ПП", "ЛЕВ", "ЦЕНТР", "ПРАВ", "ЗЛ", "КОРМА", "ЗП")
        labZones = keys.mapIndexed { index, key ->
            val d = if (key.isEmpty()) 0.0 else c.damage[key] ?: 0.0
            LabZone(
                key = key,
                label = tags[index],
                damage = d,
                text = tags[index] + (if (d != 0.0) " " + Math.round(d * 10) else ""),
            )
        }
        val broken = c.broken
        labText = "Зоны: нагрузка в баллах · Мощность " + Math.round(100 - 37 * c.engine) + "% · " +
            (if (broken != null) "Отрыв: " + IronYardData.damageName[broken] else "Колёса на месте") +
            " · Узлов на петлях: " + c.parts.values.count { it.hinge != null && !it.free } +
            " · Крепления Л / П: " + mountsText(c) +
            " · Смятие нос / корма: " + Math.round(2 * (c.crush["F"] ?: 0.0)) + " / " +
            Math.round(2 * (c.crush["B"] ?: 0.0)) + " см"
        val labels = listOf("FL" to "ПЛ", "FR" to "ПП", "BL" to "ЗЛ", "BR" to "ЗП")
        rubber = labels.map { (key, label) ->
            val raw = c.tires[key]
            val v = raw ?: 1.0
            TireChip(
                key = key,
                label = label,
                pressure = v,
                text = if (v != 0.0) Math.round(v * 100).toString() + "%" else "ОТРЫВ",
                flat = v < .55,
            )
        }
    }

    fun keyDown(code: String, repeat: Boolean = false) {
        if (state == State.MENU) return
        keys.add(code)
        if (!repeat && code == "KeyR" && state != State.OVER) reset(false)
        if (!repeat && code == "KeyP") {
            if (state == State.PLAYING) handleAction("pause")
            else if (state == State.PAUSED) handleAction("again")
        }
    }

    fun keyUp(code: String) {
        keys.remove(code)
    }

    fun blur() {
        keys.clear()
        if (state == State.PLAYING) handleAction("pause")
    }

    fun handleAction(raw: String, value: Double? = null): Boolean {
        val parsed = parseAction(raw, value) ?: return false
        applyAction(parsed)
        return true
    }

    private fun applyAction(action: ParsedAction) {
        when (action.verb) {
            "go" -> if (!busy) newHeat(1)
            "pick" -> {
                sel = action.number!!.toInt()
                noteText = "Потяни за машину, чтобы повернуть"
                garage()
            }
            "test" -> if (!busy) {
                if (mode == Mode.SHOP) launch(false) else garage()
            }
            "strike" -> launch(true)
            "fresh" -> launch(false)
            "back" -> garage()
            "pause" -> {
                messageText = "Пауза"
                summaryText = ""
                setState(State.PAUSED)
            }
            "again" -> {
                if (state == State.PAUSED) setState(State.PLAYING)
                else newHeat(if (heat == 3) 1 else heat + 1)
            }
            "sound" -> muted = !muted
            "kick" -> recoil = !recoil
            "stock" -> tune(listOf(catID to -1))
            "factory" -> factoryReset()
            "shuffle" -> shuffle()
            "tune" -> tune(listOf(action.args[0].toInt() to action.args[1].toInt()))
            "paint" -> setColor(action.args[0])
            "preset" -> {
                val preset = IronYardData.presets[action.number!!.toInt()]
                tune(preset.mapIndexed { index, n -> index to n })
            }
            "velocity" -> velocityKmh = action.number!!.toInt()
            "category" -> setCategory(action.number!!.toInt())
            "angleTest" -> {
                angleTestIndex = action.number!!.toInt()
                if (mode == Mode.TEST && state == State.MENU) launch(false)
            }
            "turn" -> turnCamera(action.number!!)
            "qa" -> runQa()
            "matrix" -> runMatrix()
        }
    }

    private fun runQa() {
        if (busy || mode != Mode.SHOP || state != State.MENU) return
        val oldSel = sel
        val oldAngle = angleTestIndex
        val oldVelocity = velocityKmh
        busy = true
        try {
            var errors = 0
            for (v in intArrayOf(25, 45, 65, 90)) {
                velocityKmh = v
                errors += bench().size
            }
            sel = oldSel
            newHeat(1)
            ready = 0.0
            keys.add("ShiftLeft")
            repeat(45) { solve(1.0 / 120.0) }
            val tc = cars[sel]
            val fast = tc.boost && tc.nos < 55 && hypot(tc.vx, tc.vz) > tc.basePower * .44
            keys.clear()
            val target = cars[(sel + 1) % 9]
            tc.x = 0.0; tc.z = 0.0; tc.yaw = 0.0; tc.vx = 0.0; tc.vz = 690.0; tc.turn = 0.0
            target.x = 0.0; target.z = tc.l + target.l + 14.0; target.yaw = PI
            target.vx = 0.0; target.vz = 0.0; target.turn = 0.0
            val reserve = tc.nos
            contact(tc, target, 0.0, 1.0, 0.0, tc.l + 7.0)
            val gained = tc.score > 0 && tc.nos > reserve
            finish()
            val snap = totals.copyOf()
            newHeat(2)
            val kept = cars.all { it.score == 0 && totals[it.i] == snap[it.i] }
            finish()
            newHeat(3)
            finish()
            val ok = fast && gained && kept && finalized && totals.all { it.isFinite() }
            noteText = "Контакты: ${324 - errors} / 324 · Серия и нитро: " + (if (ok) "OK" else "проверить")
            totals.fill(0.0)
            heat = 1
        } finally {
            dry = false
            busy = false
            sel = oldSel
            velocityKmh = oldVelocity
            angleTestIndex = oldAngle
            garage()
        }
    }

    private fun runMatrix() {
        if (busy || mode != Mode.SHOP || state != State.MENU) return
        busy = true
        try {
            val passed = matrix()
            noteText = "Таран / Спринт / Дрифт: $passed из 972 · пары ударов без ремонта"
        } catch (error: Exception) {
            noteText = "Ошибка теста: ${error.message}"
        } finally {
            busy = false
        }
    }

    // ----------------------------------------------------------------- QA suite

    fun bench(repeat: Boolean = false): List<FailRow> {
        dry = true
        mode = Mode.TEST
        val fail = ArrayList<FailRow>()
        labPass = 0
        val saved = sel
        val savedTestID = angleTestIndex
        for (testIndex in cars.indices) {
            sel = testIndex
            for (i in 0 until 9) {
                angleTestIndex = i
                reset(true)
                for (j in 0 until 126) solve(1.0 / 120.0)
                val c = cars[sel]
                val before = c.hp
                val lost = c.loss
                val pressure = HashMap(c.tires)
                val firstHit = impactTime >= 0 && c.hp < 100
                if (repeat) {
                    reset(true, true)
                    for (step in 0 until 138) solve(1.0 / 120.0)
                }
                val stable = !repeat || (
                    c.hp < before && c.loss >= lost &&
                        TIRE_KEYS.all { key ->
                            val v = c.tires[key] ?: Double.NaN
                            v.isFinite() && v <= (pressure[key] ?: 0.0) + .00001
                        }
                    )
                val expected = listOf("F", "B", "L", "R", "FL", "FR", "BL", "BR").getOrNull(i)
                val finiteYaw = (c.yaw + c.x + c.z + c.hp + c.turn + c.engine).isFinite()
                val hullOk = c.hull.all { it.all { v -> v.isFinite() } }
                val partsOk = c.parts.values.all { p ->
                    (p.mesh?.v?.all { it.isFinite() } ?: true) &&
                        p.skins.all { m -> m.v.all { it.isFinite() } }
                }
                if (firstHit && stable && impactTime >= 0 && c.hp < 100 && finiteYaw && hullOk &&
                    (expected == null || (c.damage[expected] ?: 0.0) > 0) && partsOk
                ) {
                    labPass++
                } else {
                    fail += FailRow(sel, i, lastZone, c.hp)
                }
            }
        }
        sel = saved
        angleTestIndex = savedTestID
        return fail
    }

    fun matrix(): Int {
        val old = sel
        val oldTest = angleTestIndex
        val oldVelocity = velocityKmh
        val backup = cars.map { c -> Pair(LinkedHashMap(c.parts), c.cfg.copyOf()) }
        var passed = 0
        dry = true
        try {
            for (cfg in IronYardData.presets) {
                for (c in cars) {
                    val temp = LinkedHashMap<String, CarPart>()
                    for ((key, p) in backup[c.i].first) {
                        if (key.startsWith("mod_")) continue
                        val copy = CarPart(p.key, p.objectIndex, p.px, p.py, p.pz, p.rx, p.ry, p.rz)
                        val m = p.mesh
                        if (m != null) {
                            copy.mesh = DeformMesh(m.base.copyOf(), m.base.copyOf(), m.indices?.copyOf(), null, null)
                        }
                        temp[key] = copy
                    }
                    c.parts.clear()
                    c.parts.putAll(temp)
                    cfg.copyInto(c.cfg)
                    c.spec()
                    for (id in 1..11) {
                        for (key in IronYardData.CATS[id]) temp[key]?.off = true
                        for (b in IronYardBuild.build(c.i, c.w, c.l, c.r, c.dims, id, cfg[id])) {
                            val part = CarPart("mod_" + b.key, -1, b.x, b.y, b.z)
                            for (ms in b.meshes.values) {
                                val dm = DeformMesh(ms.vertices.copyOf(), ms.vertices.copyOf(), ms.indices.copyOf(), null, null)
                                part.skins += dm
                                part.built += "skin" to dm
                            }
                            temp[part.key] = part
                        }
                    }
                    for (speed in intArrayOf(25, 45, 65, 90)) {
                        velocityKmh = speed
                        passed += 81 - bench(true).size
                    }
                }
            }
        } finally {
            for (c in cars) {
                c.parts.clear()
                c.parts.putAll(backup[c.i].first)
                backup[c.i].second.copyInto(c.cfg)
                c.spec()
            }
            dry = false
            sel = old
            angleTestIndex = oldTest
            velocityKmh = oldVelocity
            garage()
        }
        return passed
    }

    companion object {
        /** Number of quad slots in the `BrakeTrails` marks buffer. */
        private const val MARK_SLOTS = 240
        private const val MAX_SOUND_EVENTS = 32
        private const val MAX_SOUND_BACKLOG = 256
        private val DEFORM_KINDS = setOf(1, 2, 5, 6, 7, 9, 10, 11)
        private val TIRE_KEYS = listOf("FL", "FR", "BL", "BR")
        private val HINGE_KEYS = listOf(
            "lampL", "lampR", "redL", "redR", "mask", "bull", "skirtL", "skirtR",
            "exhaust", "pipe1", "pipe-1", "tip1", "tip-1",
        )
        private val GLASS_RE = Regex("^(wind|rear|port)")
        private val HEX_RE = Regex("^#[0-9a-fA-F]{6}$")
        private val SIMPLE_ACTIONS = setOf(
            "go", "test", "strike", "fresh", "back", "pause", "again", "sound", "kick",
            "stock", "factory", "shuffle", "qa", "matrix",
        )

        /**
         * Parses one `ironYardAction` string (`verb`, `verb:arg`, `tune:cat:opt`,
         * `paint:#rrggbb`). Returns null for unknown verbs or malformed args so
         * the transport can reject the command with `INVALID_INPUT`.
         */
        fun parseAction(raw: String, value: Double? = null): ParsedAction? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            val parts = text.split(':')
            val verb = parts[0]
            if (verb in SIMPLE_ACTIONS) {
                return if (parts.size == 1) ParsedAction(verb, emptyList()) else null
            }
            fun onlyOneArg(): Double? {
                if (parts.size > 2) return null
                return if (parts.size == 2) parts[1].toDoubleOrNull() else value
            }
            fun intArg(range: IntRange): Int? {
                val d = onlyOneArg() ?: return null
                if (!d.isFinite() || d != Math.floor(d)) return null
                val i = d.toInt()
                return if (i in range) i else null
            }
            return when (verb) {
                "pick" -> intArg(0..8)?.let { ParsedAction("pick", emptyList(), it.toDouble()) }
                "category" -> intArg(0..18)?.let { ParsedAction("category", emptyList(), it.toDouble()) }
                "angleTest" -> intArg(0..8)?.let { ParsedAction("angleTest", emptyList(), it.toDouble()) }
                "preset" -> intArg(0..2)?.let { ParsedAction("preset", emptyList(), it.toDouble()) }
                "velocity" -> intArg(0..400)?.takeIf { it == 25 || it == 45 || it == 65 || it == 90 }
                    ?.let { ParsedAction("velocity", emptyList(), it.toDouble()) }
                "turn" -> onlyOneArg()?.takeIf { it.isFinite() }
                    ?.let { ParsedAction("turn", emptyList(), it) }
                "tune" -> {
                    if (parts.size != 3) null else {
                        val cat = parts[1].toIntOrNull()
                        val opt = parts[2].toIntOrNull()
                        if (cat != null && cat in 0..18 && opt != null && opt in -1..10) {
                            ParsedAction("tune", listOf(cat.toString(), opt.toString()))
                        } else null
                    }
                }
                "paint" -> {
                    if (parts.size == 2 && HEX_RE.matches(parts[1])) {
                        ParsedAction("paint", listOf(parts[1]))
                    } else null
                }
                else -> null
            }
        }
    }
}
