package org.oncraft.animation

/**
 * A deterministic animation state machine over [Skeleton] clips.
 *
 * The machine owns one [AnimationPlayer] per active state. [update] first selects at most one
 * outgoing transition of the current state, then advances the active clip time(s) by `delta * speed`
 * with the state's loop mode. Transitions are evaluated on every update, including `update(0f)`, so
 * a parameter change can be observed without advancing time.
 *
 * Selection is deterministic: among all transitions whose source is the current state, whose
 * conditions all hold, and with the highest [AnimationTransition.priority], the earliest such
 * transition in the constructor list wins. Transitions are not evaluated while a crossfade is in
 * progress; the update after the crossfade completes evaluates transitions from the new current
 * state.
 *
 * A crossfade keeps both clips playing: the outgoing clip stays in [currentState] and the incoming
 * clip is exposed through [nextState]. [crossfadeWeight] is the incoming weight in `0..1` and is `0`
 * whenever no crossfade is active. A transition with `durationSeconds == 0` switches in the same
 * update and applies that update's delta to the newly entered state.
 *
 * No wall clock, global RNG or shared mutable state is involved. [reset] restores the initial state
 * and clears any crossfade; parameter values are inputs and stay unchanged (call
 * [AnimationParameterSet.reset] on [parameters] to restore their defaults).
 */
class AnimationStateMachine(
    val skeleton: Skeleton,
    states: List<AnimationState>,
    val initialState: String,
    transitions: List<AnimationTransition> = emptyList(),
    val parameters: AnimationParameterSet = AnimationParameterSet(),
) {
    val states: List<AnimationState> = states.toList()
    val transitions: List<AnimationTransition> = transitions.toList()

    private val stateByName: Map<String, AnimationState>
    private val initial: AnimationState
    private var currentPlayer: AnimationPlayer
    private var nextPlayer: AnimationPlayer? = null
    private var crossfadeElapsedSeconds: Float = 0f
    private var crossfadeDurationSeconds: Float = 0f

    var currentState: AnimationState
        private set

    var nextState: AnimationState? = null
        private set

    /** Weight of [nextState] in the active crossfade, in `0..1`; `0` when not transitioning. */
    val crossfadeWeight: Float
        get() = if (nextState == null || crossfadeDurationSeconds <= 0f) {
            0f
        } else {
            (crossfadeElapsedSeconds / crossfadeDurationSeconds).coerceIn(0f, 1f)
        }

    val isTransitioning: Boolean
        get() = nextState != null

    /** Local time of the outgoing/current clip. */
    val currentTimeSeconds: Float
        get() = currentPlayer.timeSeconds

    /** Local time of the incoming clip, or `null` when no crossfade is active. */
    val nextTimeSeconds: Float?
        get() = nextPlayer?.timeSeconds

    init {
        if (this.states.isEmpty()) {
            throw AnimationException("Animation state machine must contain at least one state")
        }

        val byName = LinkedHashMap<String, AnimationState>(this.states.size)
        for (state in this.states) {
            if (byName.put(state.name, state) != null) {
                throw AnimationException("Duplicate animation state name '${state.name}'")
            }
            state.clip.validateFor(skeleton)
        }
        stateByName = byName

        initial = byName[initialState]
            ?: throw AnimationException(
                "Animation state machine initial state '$initialState' does not exist",
            )

        for (transition in this.transitions) {
            if (!byName.containsKey(transition.from)) {
                throw AnimationException(
                    "Animation transition source state '${transition.from}' does not exist",
                )
            }
            if (!byName.containsKey(transition.to)) {
                throw AnimationException(
                    "Animation transition target state '${transition.to}' does not exist",
                )
            }
        }

        currentState = initial
        currentPlayer = createPlayer(initial)
    }

    fun setParameter(name: String, value: Float) {
        parameters.setFloat(name, value)
    }

    fun setParameter(name: String, value: Boolean) {
        parameters.setBool(name, value)
    }

    fun setParameter(name: String, value: String) {
        parameters.setString(name, value)
    }

    /**
     * Advances the machine by [deltaSeconds]. The delta must be finite and non-negative. When a
     * transition starts, the delta is applied to both the outgoing and the incoming clip; an instant
     * transition applies it to the new state only.
     */
    fun update(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds < 0f) {
            throw AnimationException(
                "Animation state machine delta must be finite and >= 0, got $deltaSeconds",
            )
        }

        if (nextState != null) {
            advanceCrossfade(deltaSeconds)
            return
        }

        val transition = selectTransition(currentState.name)
        if (transition == null) {
            currentPlayer.advance(deltaSeconds)
            return
        }

        val target = stateByName.getValue(transition.to)
        if (transition.durationSeconds == 0f) {
            enterInstant(target, deltaSeconds)
            return
        }

        nextState = target
        nextPlayer = createPlayer(target)
        crossfadeElapsedSeconds = 0f
        crossfadeDurationSeconds = transition.durationSeconds
        advanceCrossfade(deltaSeconds)
    }

    /** Samples the current pose (or the crossfaded pose) in local space. */
    fun evaluateLocal(): List<Transform> {
        val incoming = nextPlayer ?: return currentPlayer.evaluateLocal()
        val target = checkNotNull(nextState)
        return AnimationBlender.blendLocal(
            skeleton = skeleton,
            first = currentState.clip,
            firstTimeSeconds = currentPlayer.timeSeconds,
            second = target.clip,
            secondTimeSeconds = incoming.timeSeconds,
            firstWeight = 1f - crossfadeWeight,
            secondWeight = crossfadeWeight,
            firstMode = currentState.samplingMode,
            secondMode = target.samplingMode,
        )
    }

    /** Samples the current pose (or the crossfaded pose) as a local + world [Pose]. */
    fun evaluate(): Pose = skeleton.composePose(evaluateLocal())

    /** Returns to the initial state with its start time and clears any active crossfade. */
    fun reset() {
        currentState = initial
        currentPlayer = createPlayer(initial)
        nextState = null
        nextPlayer = null
        crossfadeElapsedSeconds = 0f
        crossfadeDurationSeconds = 0f
    }

    private fun advanceCrossfade(deltaSeconds: Float) {
        val incoming = checkNotNull(nextPlayer)
        currentPlayer.advance(deltaSeconds)
        incoming.advance(deltaSeconds)
        crossfadeElapsedSeconds += deltaSeconds

        if (crossfadeElapsedSeconds >= crossfadeDurationSeconds) {
            currentState = checkNotNull(nextState)
            currentPlayer = incoming
            nextState = null
            nextPlayer = null
            crossfadeElapsedSeconds = 0f
            crossfadeDurationSeconds = 0f
        }
    }

    private fun enterInstant(target: AnimationState, deltaSeconds: Float) {
        currentState = target
        currentPlayer = createPlayer(target)
        currentPlayer.advance(deltaSeconds)
        nextState = null
        nextPlayer = null
        crossfadeElapsedSeconds = 0f
        crossfadeDurationSeconds = 0f
    }

    private fun selectTransition(from: String): AnimationTransition? {
        var selected: AnimationTransition? = null
        var selectedPriority = Int.MIN_VALUE
        for (transition in transitions) {
            if (transition.from != from) continue
            if (!transition.conditions.all { it.isSatisfiedBy(parameters) }) continue
            if (selected == null || transition.priority > selectedPriority) {
                selected = transition
                selectedPriority = transition.priority
            }
        }
        return selected
    }

    private fun createPlayer(state: AnimationState): AnimationPlayer = AnimationPlayer(
        skeleton = skeleton,
        clip = state.clip,
        speed = state.speed,
        loop = state.loop,
        startTimeSeconds = state.startTimeSeconds,
    )
}
