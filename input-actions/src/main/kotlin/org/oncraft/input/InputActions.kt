package org.oncraft.input

import kotlin.math.abs

/**
 * Tick-driven action resolver.
 *
 * The owner calls [update] exactly once per engine tick with an [InputFrame]. No wall clock, thread
 * or platform event is read here: tick [tick] is a monotonically increasing counter, and the same
 * frame sequence always produces the same [ActionState]s and diagnostics.
 *
 * Resolution order:
 * 1. Active contexts are visited by descending priority, then id. A context is active when it is
 *    explicitly enabled or, while disabled, its [InputContext.predicate] holds on the current frame
 *    (see [pushContexts]/[popContexts] for saving and restoring the explicit set).
 * 2. A context owns every control referenced by its bindings, chords and chord specs. A control
 *    owned by a higher-priority context is invisible (`up` / zero) to lower contexts.
 * 3. An active chord suppresses individual bindings of both its controls inside its context; an
 *    active chord spec suppresses individual bindings of all of its controls.
 * 4. Contributions are combined per action: any active button/chord/chord-spec sets `isDown`; the
 *    contribution with the largest absolute value sets `value`; ties keep the first contribution in
 *    map order.
 *
 * Press edges are normally derived from the action's own down/up trajectory. A chord spec with a
 * [ChordSpec.primary] instead steers the action's press edge: while such a spec is active the
 * normal derivation is blocked, and `wasPressed` is true exactly on the tick when the primary is
 * newly pressed while every other control of the spec is held. Completing the spec with a control
 * other than the primary therefore produces no fresh press edge.
 *
 * Changing the active-context set clears action edge history on the next [update] (see
 * `docs/INPUT-ACTIONS.md`): held controls in the newly active context report a fresh press, actions
 * that are no longer visible report neutral, and no action can stay stuck down.
 *
 * This class is not thread-safe. Drive it from one thread, normally the simulation tick thread.
 */
class InputActions(
    val map: InputMap,
) {
    private val enabledContexts = LinkedHashMap<String, Boolean>()
    private val buffers = LinkedHashMap<ActionId, BufferEntry>()
    private var previousActionStates = LinkedHashMap<ActionId, ActionState>()
    private var actionStates: Map<ActionId, ActionState> = emptyMap()
    private var controlStates: Map<InputControl, ControlState> = emptyMap()
    private var currentTick = 0L
    private var lastActiveSignature: List<String> = emptyList()

    init {
        for (context in map.contexts()) {
            enabledContexts[context.id] = context.enabledByDefault
        }
    }

    /** Number of completed [update] calls. Starts at 0. */
    val tick: Long get() = currentTick

    /**
     * Explicitly enabled contexts, highest priority first, then id. Contexts activated only by an
     * [InputContext.predicate] on the current frame are not listed here; [update] resolves against
     * the predicate-augmented active set.
     */
    val activeContexts: List<InputContext>
        get() = map.contexts().filter { enabledContexts[it.id] == true }

    /**
     * Processes one frame and advances exactly one tick.
     *
     * Buffers armed after the previous update are decremented deterministically; see
     * [buffer] for the exact window.
     */
    fun update(frame: InputFrame) {
        currentTick += 1
        decrementBuffers()

        val active = effectiveActiveContexts(frame)
        val signature = active.map { it.id }
        if (signature != lastActiveSignature) {
            // A context switch must not leave old down/edge state behind. Treat every action as
            // neutral for edge derivation on this tick; visible held controls become fresh presses.
            previousActionStates.clear()
            lastActiveSignature = signature
        }

        controlStates = resolveControls(frame)
        val contributions = resolveContributions(frame, active)

        val next = LinkedHashMap<ActionId, ActionState>(map.actionIds().size)
        for (actionId in map.actionIds()) {
            val previous = previousActionStates[actionId] ?: ActionState.neutral(actionId)
            val contribution = contributions[actionId]
            val isDown = contribution?.isDown == true
            val value = contribution?.value ?: 0f
            // A null primaryEdge keeps the normal derivation; true/false come from an active
            // chord spec with a primary (see the class KDoc).
            val wasPressed = contribution?.primaryEdge ?: (isDown && !previous.isDown)
            val wasReleased = !isDown && previous.isDown
            val pressedTicks = when {
                !isDown -> 0
                previous.isDown -> previous.pressedTicks + 1
                else -> 1
            }
            val releasedTicks = when {
                isDown -> 0
                previous.isDown -> 1
                else -> previous.releasedTicks + 1
            }
            next[actionId] = ActionState(
                action = actionId,
                isDown = isDown,
                wasPressed = wasPressed,
                wasReleased = wasReleased,
                value = clampUnit(value),
                pressedTicks = pressedTicks,
                releasedTicks = releasedTicks,
            )
        }

        actionStates = next
        previousActionStates = LinkedHashMap(next)
    }

    /** State of [action] after the last [update]. Unknown actions are rejected. */
    fun action(action: ActionId): ActionState {
        requireAction(action)
        return actionStates[action] ?: ActionState.neutral(action)
    }

    fun action(action: String): ActionState = action(ActionId(action))

    /** State of [control] after the last [update]. Unknown but unregistered controls are neutral. */
    fun control(control: InputControl): ControlState =
        controlStates[control] ?: ControlState(control)

    /**
     * Arms a buffer for [action] for the next [ticks] calls to [update].
     *
     * A call made after update `N` is consumable after updates `N+1 .. N+ticks`; re-arming replaces
     * the previous buffer. Buffers persist across context switches and are cleared by [consumeBuffered].
     */
    fun buffer(action: ActionId, ticks: Int) {
        requireAction(action)
        if (ticks <= 0) {
            inputFailure(
                InputErrorCode.INVALID_BUFFER,
                "Buffer ticks must be positive, got $ticks",
            )
        }
        buffers[action] = BufferEntry(remaining = ticks, armedTick = currentTick)
    }

    /** Arms [action] only when it was pressed this tick. Returns whether it was pressed. */
    fun bufferIfPressed(action: ActionId, ticks: Int): Boolean {
        val pressed = action(action).wasPressed
        if (pressed) {
            buffer(action, ticks)
        }
        return pressed
    }

    /** Alias for [buffer]; documents the `buffered(action, ticks)` foundation vocabulary. */
    fun buffered(action: ActionId, ticks: Int) {
        buffer(action, ticks)
    }

    /** Consumes an armed buffer. Returns false when there is none or it already expired. */
    fun consumeBuffered(action: ActionId): Boolean {
        requireAction(action)
        val entry = buffers[action] ?: return false
        if (entry.remaining <= 0) {
            buffers.remove(action)
            return false
        }
        buffers.remove(action)
        return true
    }

    /** Remaining consumable updates for [action], or 0 when nothing is buffered. */
    fun bufferedTicks(action: ActionId): Int {
        requireAction(action)
        return buffers[action]?.remaining ?: 0
    }

    fun enableContext(id: String) {
        setContextEnabled(id, true)
    }

    fun disableContext(id: String) {
        setContextEnabled(id, false)
    }

    /**
     * Enables or disables a context. The change is applied on the next [update], which also clears
     * action edge history so no previously held action remains logically down.
     */
    fun setContextEnabled(id: String, enabled: Boolean) {
        if (!enabledContexts.containsKey(id)) {
            inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$id'")
        }
        enabledContexts[id] = enabled
    }

    fun isContextEnabled(id: String): Boolean {
        if (!enabledContexts.containsKey(id)) {
            inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$id'")
        }
        return enabledContexts[id] == true
    }

    /**
     * Captures the enabled state of every context into an immutable [ContextSnapshot].
     *
     * Use this before opening a nested UI state and [popContexts] when closing it, so the context
     * set is restored exactly instead of having to replay individual enable/disable calls. The
     * snapshot is independent of later [setContextEnabled] calls and of predicate-driven
     * activation, which is derived from frames rather than persisted.
     */
    fun pushContexts(): ContextSnapshot = ContextSnapshot.of(LinkedHashMap(enabledContexts))

    /**
     * Restores the enabled state captured by [pushContexts].
     *
     * Contexts covered by the snapshot are set back to their captured values; the change is applied
     * on the next [update], which also clears action edge history so no previously held action stays
     * logically down. Predicate-driven activation is unaffected. The receiver is never left
     * partially modified: an unknown context id in the snapshot fails before any mutation.
     */
    fun popContexts(snapshot: ContextSnapshot) {
        val entries = snapshot.enabledEntries()
        for (id in entries.keys) {
            if (!enabledContexts.containsKey(id)) {
                inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$id' in context snapshot")
            }
        }
        for ((id, enabled) in entries) {
            enabledContexts[id] = enabled
        }
    }

    /** Stable snapshot for logs and tests. */
    fun diagnostics(): InputDiagnostics {
        val contextDiagnostics = map.contexts().map { context ->
            InputContextDiagnostic(
                id = context.id,
                priority = context.priority,
                enabled = enabledContexts[context.id] == true,
                enabledByDefault = context.enabledByDefault,
            )
        }
        val actionDiagnostics = map.actionIds().map { actionId ->
            val state = actionStates[actionId] ?: ActionState.neutral(actionId)
            InputActionDiagnostic(
                action = actionId,
                isDown = state.isDown,
                wasPressed = state.wasPressed,
                wasReleased = state.wasReleased,
                value = state.value,
                pressedTicks = state.pressedTicks,
                releasedTicks = state.releasedTicks,
                bufferedTicks = buffers[actionId]?.remaining ?: 0,
            )
        }
        val controlDiagnostics = map.controls().map { control ->
            val state = controlStates[control] ?: ControlState(control)
            InputControlDiagnostic(
                control = control,
                isDown = state.isDown,
                wasPressed = state.wasPressed,
                wasReleased = state.wasReleased,
                value = state.value,
            )
        }
        return InputDiagnostics(
            tick = currentTick,
            activeContext = activeContexts.firstOrNull()?.id,
            contexts = contextDiagnostics,
            actions = actionDiagnostics,
            controls = controlDiagnostics,
        )
    }

    private fun requireAction(action: ActionId) {
        if (!map.hasAction(action)) {
            inputFailure(InputErrorCode.UNKNOWN_ACTION, "Unknown action '$action'")
        }
    }

    /**
     * Contexts active for this frame: every explicitly enabled context plus every context whose
     * [InputContext.predicate] holds on [frame] while it is not explicitly enabled. Explicit
     * enablement takes precedence, so a predicate is only consulted for contexts that are currently
     * disabled. The result follows the canonical context order (descending priority, then id), so it
     * is deterministic and never depends on registration order.
     */
    private fun effectiveActiveContexts(frame: InputFrame): List<InputContext> {
        val result = ArrayList<InputContext>(map.contexts().size)
        for (context in map.contexts()) {
            val enabled = enabledContexts[context.id] == true
            val predicateActive = !enabled && context.predicate?.invoke(frame) == true
            if (enabled || predicateActive) {
                result += context
            }
        }
        return immutableList(result)
    }

    private fun decrementBuffers() {
        val iterator = buffers.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            // Skip the first update after arming so that `ticks` is the number of updates during
            // which the consumer can actually observe the buffer.
            if (entry.armedTick < currentTick - 1) {
                entry.remaining -= 1
                if (entry.remaining <= 0) {
                    iterator.remove()
                }
            }
        }
    }

    private fun resolveControls(frame: InputFrame): Map<InputControl, ControlState> {
        val controls = LinkedHashSet<InputControl>()
        controls.addAll(controlStates.keys)
        controls.addAll(frame.buttonControls())
        controls.addAll(frame.axisControls())

        val next = LinkedHashMap<InputControl, ControlState>(controls.size)
        for (control in controls.sorted()) {
            val previous = controlStates[control] ?: ControlState(control)
            val present = frame.contains(control)
            if (!present && !previous.isDown && previous.value == 0f) {
                continue
            }
            val value = if (control.isButton) {
                if (frame.isDown(control)) 1f else 0f
            } else {
                frame.axisValue(control)
            }
            val isDown = value != 0f
            val heldTicks = when {
                !isDown -> 0
                previous.isDown -> previous.heldTicks + 1
                else -> 1
            }
            next[control] = ControlState(
                control = control,
                isDown = isDown,
                wasPressed = isDown && !previous.isDown,
                wasReleased = !isDown && previous.isDown,
                value = value,
                heldTicks = heldTicks,
            )
        }
        return next
    }

    private fun resolveContributions(
        frame: InputFrame,
        active: List<InputContext>,
    ): Map<ActionId, Accumulator> {
        val contributions = LinkedHashMap<ActionId, Accumulator>()
        val consumed = HashSet<InputControl>()

        for (context in active) {
            val bindings = map.bindingsInContext(context.id)
            val chords = map.chordsInContext(context.id)
            val chordSpecs = map.chordSpecsInContext(context.id)

            val activeChords = ArrayList<ChordBinding>()
            for (entry in chords) {
                val chord = entry.binding.chord
                val visible = chord.first !in consumed && chord.second !in consumed
                if (visible && frame.isDown(chord.first) && frame.isDown(chord.second)) {
                    activeChords += entry.binding
                }
            }

            val activeChordSpecs = ArrayList<ContextActionChordSpec>()
            for (entry in chordSpecs) {
                val controls = entry.binding.chordSpec.controls
                val visible = controls.none { it in consumed }
                if (visible && controls.all { frame.isDown(it) }) {
                    activeChordSpecs += entry
                }
            }

            val suppressed = HashSet<InputControl>()
            for (chordBinding in activeChords) {
                suppressed += chordBinding.chord.first
                suppressed += chordBinding.chord.second
            }
            for (entry in activeChordSpecs) {
                suppressed += entry.binding.chordSpec.controls
            }

            // A physical-key binding wins over logical key bindings for the same action in the
            // same context. Adapters may emit both layers for one key event, so this avoids a
            // second, layout-dependent contribution when the user authored a physical binding.
            val physicalActions = HashSet<ActionId>()
            for (entry in bindings) {
                val binding = entry.binding
                if (binding.control is InputControl.PhysicalKey &&
                    binding.control !in consumed &&
                    binding.control !in suppressed &&
                    frame.isDown(binding.control)
                ) {
                    physicalActions += entry.action
                }
            }

            for (entry in bindings) {
                val binding = entry.binding
                if (binding.control in consumed || binding.control in suppressed) {
                    continue
                }
                if (binding.control is InputControl.Key && entry.action in physicalActions) {
                    continue
                }
                when {
                    binding.control.isButton -> {
                        if (frame.isDown(binding.control)) {
                            val factor = rampFactor(
                                binding.ramp,
                                controlStates[binding.control]?.heldTicks ?: 0,
                            )
                            contribution(contributions, entry.action).add(
                                isDown = true,
                                value = signedScale(binding.scale, binding.invert) * factor,
                            )
                        }
                    }

                    else -> {
                        val raw = frame.axisValue(binding.control)
                        val deadZoned = applyDeadZone(raw, binding.deadZone)
                        val value = clampUnit(
                            (if (binding.invert) -deadZoned else deadZoned) * binding.scale,
                        )
                        contribution(contributions, entry.action).add(
                            isDown = value != 0f,
                            value = value,
                        )
                    }
                }
            }

            for (entry in chords) {
                if (entry.binding in activeChords) {
                    contribution(contributions, entry.action).add(
                        isDown = true,
                        value = signedScale(entry.binding.scale, entry.binding.invert),
                    )
                }
            }

            for (entry in activeChordSpecs) {
                val binding = entry.binding
                contribution(contributions, entry.action).add(
                    isDown = true,
                    value = signedScale(binding.scale, binding.invert),
                )
                val primary = binding.chordSpec.primary
                if (primary != null) {
                    // The normal completion edge is blocked while the primary spec is active; the
                    // press edge follows the primary instead. controlStates already holds this
                    // tick's state, so `wasPressed` here means "newly pressed this tick".
                    val accumulator = contribution(contributions, entry.action)
                    if (accumulator.primaryEdge == null) {
                        accumulator.primaryEdge = false
                    }
                    if (controlStates[primary]?.wasPressed == true) {
                        accumulator.primaryEdge = true
                    }
                }
            }

            consumed += map.controlsInContext(context.id)
        }
        return contributions
    }

    private fun contribution(
        contributions: MutableMap<ActionId, Accumulator>,
        action: ActionId,
    ): Accumulator = contributions.getOrPut(action) { Accumulator() }

    private class Accumulator {
        var isDown: Boolean = false
        var value: Float = 0f

        /**
         * Press-edge override for this action's [wasPressed], set while an active chord spec with
         * a [ChordSpec.primary] is contributing: `true` when the primary was newly pressed this
         * tick, `false` to block the normal completion edge, `null` when no primary spec decided
         * this action's edge.
         */
        var primaryEdge: Boolean? = null
        private var hasValue: Boolean = false

        fun add(isDown: Boolean, value: Float) {
            if (isDown) {
                this.isDown = true
            }
            if (!hasValue || abs(value) > abs(this.value)) {
                this.value = value
                hasValue = true
            }
        }
    }

    private data class BufferEntry(
        var remaining: Int,
        val armedTick: Long,
    )
}

private fun signedScale(scale: Float, invert: Boolean): Float =
    clampUnit(if (invert) -scale else scale)

private fun rampFactor(ramp: Float?, heldTicks: Int): Float =
    if (ramp == null) 1f else clampUnit(heldTicks * ramp)
