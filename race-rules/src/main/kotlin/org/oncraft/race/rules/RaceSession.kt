package org.oncraft.race.rules

import kotlin.math.min

/**
 * Deterministic race rules driven by explicit simulation ticks.
 *
 * The caller supplies a monotonically increasing tick and the observed per-car progress. The
 * session never reads a wall clock and never uses randomness.
 *
 * ### Tick and phase semantics
 *
 * * Tick `0` is the first countdown tick. With `countdownTicks = N`, ticks `0..N-1` are
 *   [RacePhase.COUNTDOWN] and the first tick at which the phase becomes
 *   [RacePhase.RACING] is `N`.
 * * The race clock starts at the first tick observed while racing (normally `N`). Lap times are
 *   `completionTick - lapStartTick`.
 * * Laps are detected from an increment of [RaceCarProgress.lapsCompleted]. An increment of more
 *   than one per tick is rejected; a decrease (for example a demo reset) re-baselines that car's
 *   lap clock without emitting a lap event.
 * * A car finishes when its observed `lapsCompleted` reaches [RaceRulesConfig.lapCount]. The
 *   session enters [RacePhase.FINISHED] once every car it has seen is finished.
 *
 * ### Missing cars
 *
 * Cars omitted from a [step] call keep their last state but do not advance. A car seen for the
 * first time is registered on the tick it first appears; while racing, its lap clock starts at
 * that tick. Cars may appear or disappear between ticks without disturbing other cars.
 */
class RaceSession(
    val config: RaceRulesConfig,
) {
    private val cars = LinkedHashMap<String, MutableCarState>()
    private var currentTick: Long = -1L
    private var currentPhase: RacePhase = initialPhase()
    private var raceStartTick: Long? = null
    private var finishCounter: Int = 0

    val tick: Long
        get() = currentTick

    val phase: RacePhase
        get() = currentPhase

    /** Ticks left before the first racing tick; zero outside [RacePhase.COUNTDOWN]. */
    val countdownRemainingTicks: Long
        get() = if (currentPhase == RacePhase.COUNTDOWN) {
            (config.countdownTicks - (currentTick + 1L)).coerceAtLeast(0L)
        } else {
            0L
        }

    fun car(id: String): RaceCarState? = cars[id]?.toSnapshot()

    /** Cars in stable id order. */
    fun cars(): List<RaceCarState> = cars.values.map { it.toSnapshot() }.sortedBy { it.id }

    /** Current classification. See [RaceStanding] ordering in [RaceSession]. */
    fun standings(): List<RaceStanding> {
        val ordered = cars.values.toList().sortedWith(standingComparator)
        return ordered.mapIndexed { index, car ->
            RaceStanding(
                rank = index + 1,
                carId = car.id,
                lapsCompleted = car.lapsCompleted,
                nextCheckpointIndex = car.nextCheckpointIndex,
                progress = car.progress,
                finished = car.finished,
                finishTick = car.finishTick,
                lastLapTicks = car.lastLapTicks,
                bestLapTicks = car.bestLapTicks,
            )
        }
    }

    /**
     * Clears all cars and rewinds the session to a fresh countdown. The caller is responsible for
     * resetting the underlying car simulations; later observations are re-baselined normally.
     */
    fun restart() {
        cars.clear()
        currentTick = -1L
        currentPhase = initialPhase()
        raceStartTick = null
        finishCounter = 0
    }

    /**
     * Advances the rules by one explicit tick.
     *
     * Progress entries are validated and processed in id order, so reordering the input list does
     * not change finish positions or events. Duplicate ids, negative ticks, non-increasing ticks
     * and out-of-range checkpoint indices are rejected with [IllegalArgumentException].
     */
    fun step(tick: Long, progress: List<RaceCarProgress>): RaceTickResult {
        require(tick >= 0L) { "Race tick must be non-negative, got $tick" }
        require(tick > currentTick) {
            "Race tick must increase monotonically: last=$currentTick next=$tick"
        }

        val ordered = progress.sortedBy { it.id }
        val seen = HashSet<String>(ordered.size)
        for (car in ordered) {
            require(car.id.isNotBlank()) { "Race car id must not be blank" }
            require(car.nextCheckpointIndex < config.checkpointCount) {
                "nextCheckpointIndex must be in 0 until ${config.checkpointCount} " +
                    "for car '${car.id}', got ${car.nextCheckpointIndex}"
            }
            require(seen.add(car.id)) { "Duplicate race car id '${car.id}'" }
        }

        val events = ArrayList<RaceEvent>()
        currentTick = tick
        advancePhase(tick, events)

        for (update in ordered) {
            val existing = cars[update.id]
            if (existing == null) {
                val car = MutableCarState(
                    id = update.id,
                    lapsCompleted = update.lapsCompleted,
                    nextCheckpointIndex = update.nextCheckpointIndex,
                    progress = update.progress,
                    lapStartTick = if (currentPhase == RacePhase.RACING) tick else null,
                )
                cars[update.id] = car
                if (currentPhase == RacePhase.RACING) {
                    markFinishedIfDue(car, tick, events)
                }
                continue
            }
            applyProgress(existing, update, tick, events)
        }

        if (currentPhase == RacePhase.RACING && cars.isNotEmpty() && cars.values.all { it.finished }) {
            val from = currentPhase
            currentPhase = RacePhase.FINISHED
            events += RaceEvent.PhaseChanged(tick, from, currentPhase)
        }

        return RaceTickResult(
            tick = tick,
            phase = currentPhase,
            countdownRemainingTicks = countdownRemainingTicks,
            cars = cars(),
            standings = standings(),
            events = events,
        )
    }

    private fun advancePhase(tick: Long, events: MutableList<RaceEvent>) {
        if (currentPhase == RacePhase.COUNTDOWN && tick >= config.countdownTicks) {
            val from = currentPhase
            currentPhase = RacePhase.RACING
            raceStartTick = tick
            events += RaceEvent.PhaseChanged(tick, from, currentPhase)
            cars.values
                .sortedBy { it.id }
                .forEach { car ->
                    car.lapStartTick = car.lapStartTick ?: tick
                    markFinishedIfDue(car, tick, events)
                }
        } else if (currentPhase == RacePhase.RACING && raceStartTick == null) {
            raceStartTick = tick
            cars.values.forEach { car -> car.lapStartTick = car.lapStartTick ?: tick }
        }
    }

    private fun applyProgress(
        car: MutableCarState,
        update: RaceCarProgress,
        tick: Long,
        events: MutableList<RaceEvent>,
    ) {
        if (update.lapsCompleted < car.lapsCompleted) {
            // A reset/teleport moved the car back. Re-baseline silently instead of emitting a
            // bogus lap and keep the rest of the session untouched.
            car.lapsCompleted = update.lapsCompleted
            car.lapStartTick = if (currentPhase == RacePhase.RACING) tick else null
        } else {
            val lapDelta = update.lapsCompleted - car.lapsCompleted
            require(lapDelta <= 1) {
                "lapsCompleted may increase by at most one per tick for car '${car.id}': " +
                    "${car.lapsCompleted} -> ${update.lapsCompleted}"
            }
            if (lapDelta == 1) {
                when (currentPhase) {
                    RacePhase.RACING -> {
                        val lapStart = car.lapStartTick ?: tick
                        val lapTicks = (tick - lapStart).coerceAtLeast(0L)
                        car.lapsCompleted = update.lapsCompleted
                        car.lapStartTick = tick
                        car.lastLapTicks = lapTicks
                        car.bestLapTicks = min(car.bestLapTicks ?: lapTicks, lapTicks)
                        events += RaceEvent.LapCompleted(
                            tick = tick,
                            carId = car.id,
                            lapNumber = update.lapsCompleted,
                            lapTicks = lapTicks,
                            bestLapTicks = car.bestLapTicks ?: lapTicks,
                        )
                        markFinishedIfDue(car, tick, events)
                    }

                    RacePhase.FINISHED -> {
                        // The classification is final. Keep the observed progress for late
                        // observations, but do not record further laps or finishes.
                        car.lapsCompleted = update.lapsCompleted
                        car.lapStartTick = null
                    }

                    RacePhase.COUNTDOWN -> throw IllegalArgumentException(
                        "Lap completion is not allowed for car '${car.id}' while phase is $currentPhase",
                    )
                }
            }
        }

        car.nextCheckpointIndex = update.nextCheckpointIndex
        car.progress = update.progress
    }

    private fun markFinishedIfDue(
        car: MutableCarState,
        tick: Long,
        events: MutableList<RaceEvent>,
    ) {
        if (car.finished || car.lapsCompleted < config.lapCount) {
            return
        }
        car.finished = true
        car.finishTick = tick
        finishCounter += 1
        car.finishPosition = finishCounter
        events += RaceEvent.CarFinished(
            tick = tick,
            carId = car.id,
            position = finishCounter,
            totalTicks = (tick - (raceStartTick ?: tick)).coerceAtLeast(0L),
        )
    }

    private fun initialPhase(): RacePhase =
        if (config.countdownTicks == 0L) RacePhase.RACING else RacePhase.COUNTDOWN

    private class MutableCarState(
        val id: String,
        var lapsCompleted: Int,
        var nextCheckpointIndex: Int,
        var progress: Float,
        var lapStartTick: Long?,
        var lastLapTicks: Long? = null,
        var bestLapTicks: Long? = null,
        var finished: Boolean = false,
        var finishTick: Long? = null,
        var finishPosition: Int? = null,
    ) {
        fun toSnapshot(): RaceCarState = RaceCarState(
            id = id,
            lapsCompleted = lapsCompleted,
            nextCheckpointIndex = nextCheckpointIndex,
            progress = progress,
            lapStartTick = lapStartTick,
            lastLapTicks = lastLapTicks,
            bestLapTicks = bestLapTicks,
            finished = finished,
            finishTick = finishTick,
            finishPosition = finishPosition,
        )
    }

    private companion object {
        /**
         * Finished cars rank by finish tick and then id. Unfinished cars rank by laps, next
         * checkpoint, progress and finally id, so equal progress is always broken stably.
         */
        val standingComparator: Comparator<MutableCarState> = Comparator { left, right ->
            when {
                left.finished && right.finished ->
                    compareValues(left.finishTick, right.finishTick)
                        .takeIf { it != 0 }
                        ?: left.id.compareTo(right.id)

                left.finished -> -1
                right.finished -> 1
                else -> {
                    val laps = right.lapsCompleted.compareTo(left.lapsCompleted)
                    if (laps != 0) {
                        laps
                    } else {
                        val checkpoint =
                            right.nextCheckpointIndex.compareTo(left.nextCheckpointIndex)
                        if (checkpoint != 0) {
                            checkpoint
                        } else {
                            val progress = right.progress.compareTo(left.progress)
                            if (progress != 0) progress else left.id.compareTo(right.id)
                        }
                    }
                }
            }
        }
    }
}
