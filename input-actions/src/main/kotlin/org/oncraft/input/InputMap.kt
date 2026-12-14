package org.oncraft.input

import java.util.TreeSet

/**
 * Immutable action map: actions, contexts and their bindings.
 *
 * Build one with [builder]:
 *
 * ```kotlin
 * val map = InputMap.builder()
 *     .context("gameplay", priority = InputContext.GAMEPLAY_PRIORITY)
 *     .context("menu", priority = InputContext.MENU_PRIORITY, enabledByDefault = false)
 *     .addAction(ActionId("move.forward"))
 *     .addAction(ActionId("menu.confirm"))
 *     .bind("gameplay", ActionId("move.forward"), InputControl.Key("W"))
 *     .bind("menu", ActionId("menu.confirm"), InputControl.Key("Enter"))
 *     .build()
 * ```
 *
 * Duplicate action ids and duplicate context ids are rejected when they are added. A binding may
 * only target an action that was already added; its context may be declared before or after the
 * binding, and is validated on [Builder.build]. Registering the exact same binding twice in one
 * context is rejected. The same control may feed several actions (fan-out) and may be bound in
 * several contexts; context priority decides which one sees it.
 *
 * Bindings carry optional [BindingSlot]/[BindingKind] metadata. Slots label bindings for settings
 * UIs; kinds control reassignment: [BindingKind.FIXED] bindings survive profile merges and are
 * rejected by [rebind]/[removeBinding], while [BindingKind.HIDDEN] bindings are runtime-equivalent
 * to [BindingKind.ASSIGNABLE] and only hidden from UIs.
 *
 * The map is immutable after [Builder.build]. [toBuilder] performs an explicit copy-on-rebuild.
 * Public collections are unmodifiable copies, and builder changes after a build never affect an
 * already-built map.
 */
class InputMap private constructor(
    private val actionList: List<ActionDefinition>,
    private val contextList: List<InputContext>,
) {
    private val actionsById: Map<ActionId, ActionDefinition> = actionList.associateBy { it.id }
    private val contextsById: Map<String, InputContext> = contextList.associateBy { it.id }

    private val bindingsByContext: Map<String, List<ContextActionBinding>>
    private val chordsByContext: Map<String, List<ContextActionChord>>
    private val chordSpecsByContext: Map<String, List<ContextActionChordSpec>>
    private val controlsByContext: Map<String, Set<InputControl>>
    private val allControls: List<InputControl>
    private val sortedActionIds: List<ActionId>
    private val sortedContexts: List<InputContext>

    init {
        val bindings = LinkedHashMap<String, MutableList<ContextActionBinding>>()
        val chords = LinkedHashMap<String, MutableList<ContextActionChord>>()
        val chordSpecs = LinkedHashMap<String, MutableList<ContextActionChordSpec>>()
        val controls = LinkedHashMap<String, MutableSet<InputControl>>()
        val all = TreeSet<InputControl>()

        for (action in actionList) {
            for (scoped in action.bindings) {
                if (!contextsById.containsKey(scoped.contextId)) {
                    inputFailure(
                        InputErrorCode.UNKNOWN_CONTEXT,
                        "Action '${action.id}' is bound in unknown context '${scoped.contextId}'",
                    )
                }
                bindings.getOrPut(scoped.contextId) { ArrayList() }
                    .add(ContextActionBinding(action.id, scoped.binding))
                controls.getOrPut(scoped.contextId) { TreeSet() }
                    .add(scoped.binding.control)
                all.add(scoped.binding.control)
            }
            for (scoped in action.chords) {
                if (!contextsById.containsKey(scoped.contextId)) {
                    inputFailure(
                        InputErrorCode.UNKNOWN_CONTEXT,
                        "Action '${action.id}' has a chord in unknown context '${scoped.contextId}'",
                    )
                }
                chords.getOrPut(scoped.contextId) { ArrayList() }
                    .add(ContextActionChord(action.id, scoped.binding))
                val contextControls = controls.getOrPut(scoped.contextId) { TreeSet() }
                contextControls.add(scoped.binding.chord.first)
                contextControls.add(scoped.binding.chord.second)
                all.add(scoped.binding.chord.first)
                all.add(scoped.binding.chord.second)
            }
            for (scoped in action.chordSpecs) {
                if (!contextsById.containsKey(scoped.contextId)) {
                    inputFailure(
                        InputErrorCode.UNKNOWN_CONTEXT,
                        "Action '${action.id}' has a chord spec in unknown context '${scoped.contextId}'",
                    )
                }
                chordSpecs.getOrPut(scoped.contextId) { ArrayList() }
                    .add(ContextActionChordSpec(action.id, scoped.binding))
                val contextControls = controls.getOrPut(scoped.contextId) { TreeSet() }
                for (control in scoped.binding.chordSpec.controls) {
                    contextControls.add(control)
                    all.add(control)
                }
            }
        }

        bindingsByContext = freeze(bindings)
        chordsByContext = freeze(chords)
        chordSpecsByContext = freeze(chordSpecs)
        controlsByContext = immutableMap(controls.mapValues { immutableSet(it.value) })
        allControls = immutableList(all)
        sortedActionIds = immutableList(actionList.map { it.id }.sorted())
        sortedContexts = immutableList(contextList.sorted())
    }

    /** All actions, sorted by [ActionId]. */
    fun actions(): List<ActionDefinition> = immutableList(actionList.sortedBy { it.id })

    /** All action ids, sorted lexicographically. */
    fun actionIds(): List<ActionId> = sortedActionIds

    /** All contexts, sorted by descending priority and then id. */
    fun contexts(): List<InputContext> = sortedContexts

    /** Every control referenced by a binding, chord or chord spec, sorted by [InputControl.stableId]. */
    fun controls(): List<InputControl> = allControls

    /**
     * Direct bindings of [control], in canonical context/action order.
     *
     * Contexts are visited by descending priority and then id (the same order as [contexts]);
     * within one context results are sorted by action id. Chords and chord specs are not returned;
     * use [actionsUsing] to include them.
     */
    fun bindingsFor(control: InputControl): List<ScopedActionBinding> = immutableList(
        sortedContexts.flatMap { context ->
            bindingsByContext[context.id].orEmpty()
                .filter { it.binding.control == control }
                .sortedBy { it.action }
                .map { ScopedActionBinding(context.id, it.action, it.binding) }
        },
    )

    /**
     * Action ids that reference [control] in a direct binding, chord or chord spec.
     *
     * The result is sorted lexicographically and deduplicated. This is the query a settings or
     * HUD screen uses to answer "what does this control do?" without walking the whole map.
     */
    fun actionsUsing(control: InputControl): List<ActionId> = immutableList(
        actionList
            .filter { action ->
                action.bindings.any { it.binding.control == control } ||
                    action.chords.any {
                        it.binding.chord.first == control || it.binding.chord.second == control
                    } ||
                    action.chordSpecs.any { control in it.binding.chordSpec.controls }
            }
            .map { it.id }
            .sorted(),
    )

    /**
     * First direct binding of [control] in canonical context/action order, or `null`.
     *
     * The highest-priority context wins; within it the lowest action id wins. Chords and chord
     * specs are ignored. Use [bindingsFor] when every binding is needed.
     */
    fun currentBindingFor(control: InputControl): ActionBinding? =
        bindingsFor(control).firstOrNull()?.binding

    /** Returns the action definition or `null`. */
    fun action(id: ActionId): ActionDefinition? = actionsById[id]

    /** Returns the context or `null`. */
    fun context(id: String): InputContext? = contextsById[id]

    /** Captures this map in the canonical `oncraft.input-map` v2 representation. */
    fun toConfig(): InputMapConfig = InputMapConfig.from(this)

    /**
     * Returns a copy with [control] added to [action] in [context].
     *
     * The action and context must already exist. Adding the exact same tuple twice fails with
     * [InputErrorCode.DUPLICATE_BINDING]; [slot] and [kind] are metadata and do not distinguish
     * tuples. The receiver is never modified.
     */
    fun addBinding(
        context: String,
        action: ActionId,
        control: InputControl,
        scale: Float = 1f,
        deadZone: Float = 0f,
        invert: Boolean = false,
        slot: BindingSlot = BindingSlot.PRIMARY,
        kind: BindingKind = BindingKind.ASSIGNABLE,
        ramp: Float? = null,
    ): InputMap {
        if (!contextsById.containsKey(context)) {
            inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$context'")
        }
        return toBuilder()
            .bind(context, action, control, scale, deadZone, invert, slot, kind, ramp)
            .build()
    }

    fun addBinding(
        context: String,
        action: String,
        control: InputControl,
        scale: Float = 1f,
        deadZone: Float = 0f,
        invert: Boolean = false,
        slot: BindingSlot = BindingSlot.PRIMARY,
        kind: BindingKind = BindingKind.ASSIGNABLE,
        ramp: Float? = null,
    ): InputMap = addBinding(
        context,
        ActionId(action),
        control,
        scale,
        deadZone,
        invert,
        slot,
        kind,
        ramp,
    )

    /** Copy-on-write alias for [addBinding] with an already-built [ActionBinding]. */
    fun withBinding(context: String, action: ActionId, binding: ActionBinding): InputMap =
        addBinding(
            context = context,
            action = action,
            control = binding.control,
            scale = binding.scale,
            deadZone = binding.deadZone,
            invert = binding.invert,
            slot = binding.slot,
            kind = binding.kind,
            ramp = binding.ramp,
        )

    /**
     * Returns a copy with [oldControl] replaced by [newControl] on [action] in [context].
     *
     * Existing `scale`, `deadZone`, `invert`, `slot` and `kind` are preserved unless the
     * corresponding argument is non-null. Exactly one binding of [oldControl] must exist in that
     * context; rebinding an ambiguous multi-sensitivity tuple is rejected. A replacement that
     * duplicates another binding fails with [InputErrorCode.DUPLICATE_BINDING]. A [BindingKind.FIXED]
     * binding cannot be reassigned and fails with [InputErrorCode.FIXED_BINDING]. The receiver is
     * never modified.
     */
    fun rebind(
        action: ActionId,
        context: String,
        oldControl: InputControl,
        newControl: InputControl,
        scale: Float? = null,
        deadZone: Float? = null,
        invert: Boolean? = null,
    ): InputMap {
        if (!contextsById.containsKey(context)) {
            inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$context'")
        }
        val definition = actionsById[action]
            ?: inputFailure(InputErrorCode.UNKNOWN_ACTION, "Unknown action '$action'")
        val matches = definition.bindings.filter {
            it.contextId == context && it.binding.control == oldControl
        }
        if (matches.isEmpty()) {
            inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Action '$action' has no binding for '$oldControl' in context '$context'",
            )
        }
        if (matches.size > 1) {
            inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Action '$action' has ${matches.size} bindings for '$oldControl' in context " +
                    "'$context'; rebinding an ambiguous tuple is not supported",
            )
        }
        val existing = matches.single().binding
        if (existing.kind == BindingKind.FIXED) {
            inputFailure(
                InputErrorCode.FIXED_BINDING,
                "Binding '$oldControl' of action '$action' in context '$context' is fixed " +
                    "and cannot be reassigned",
            )
        }
        val replacement = ActionBinding(
            control = newControl,
            scale = scale ?: existing.scale,
            deadZone = deadZone ?: existing.deadZone,
            invert = invert ?: existing.invert,
            slot = existing.slot,
            kind = existing.kind,
            ramp = existing.ramp,
        )
        val target = matches.single()
        val duplicate = definition.bindings.any { candidate ->
            candidate !== target &&
                candidate.contextId == context &&
                candidate.binding.control == newControl &&
                candidate.binding.scale == replacement.scale &&
                candidate.binding.deadZone == replacement.deadZone &&
                candidate.binding.invert == replacement.invert &&
                candidate.binding.ramp == replacement.ramp
        }
        if (duplicate) {
            inputFailure(
                InputErrorCode.DUPLICATE_BINDING,
                "Rebinding '$oldControl' to '$newControl' on '$action' in context '$context' " +
                    "would duplicate an existing binding",
            )
        }
        val updatedActions = actionList.map { current ->
            if (current.id != action) {
                current
            } else {
                ActionDefinition(
                    id = current.id,
                    bindings = current.bindings.map { scoped ->
                        if (scoped === target) ScopedBinding(context, replacement) else scoped
                    },
                    chords = current.chords,
                    chordSpecs = current.chordSpecs,
                )
            }
        }
        return InputMap(immutableList(updatedActions), immutableList(contextList))
    }

    fun rebind(
        action: String,
        context: String,
        oldControl: InputControl,
        newControl: InputControl,
        scale: Float? = null,
        deadZone: Float? = null,
        invert: Boolean? = null,
    ): InputMap = rebind(ActionId(action), context, oldControl, newControl, scale, deadZone, invert)

    /**
     * Returns a copy with every binding of [control] removed from [action] in [context].
     *
     * Multiple sensitivity variants for the same control are removed together. At least one binding
     * must match. A [BindingKind.FIXED] binding cannot be removed and fails with
     * [InputErrorCode.FIXED_BINDING]. The receiver is never modified.
     */
    fun removeBinding(context: String, action: ActionId, control: InputControl): InputMap {
        if (!contextsById.containsKey(context)) {
            inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$context'")
        }
        if (!actionsById.containsKey(action)) {
            inputFailure(InputErrorCode.UNKNOWN_ACTION, "Unknown action '$action'")
        }
        val definition = actionsById[action]!!
        if (definition.bindings.any {
                it.contextId == context && it.binding.control == control && it.binding.kind == BindingKind.FIXED
            }
        ) {
            inputFailure(
                InputErrorCode.FIXED_BINDING,
                "Binding '$control' of action '$action' in context '$context' is fixed " +
                    "and cannot be removed",
            )
        }
        var removed = false
        val updatedActions = actionList.map { current ->
            if (current.id != action) {
                current
            } else {
                val retained = current.bindings.filterNot {
                    it.contextId == context && it.binding.control == control
                }
                if (retained.size == current.bindings.size) {
                    current
                } else {
                    removed = true
                    ActionDefinition(current.id, retained, current.chords, current.chordSpecs)
                }
            }
        }
        if (!removed) {
            inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Action '$action' has no binding for '$control' in context '$context'",
            )
        }
        return InputMap(immutableList(updatedActions), immutableList(contextList))
    }

    fun removeBinding(context: String, action: String, control: InputControl): InputMap =
        removeBinding(context, ActionId(action), control)

    /** Explicit immutable rebuild. The returned builder starts as a copy of this map. */
    fun toBuilder(): Builder {
        val builder = Builder()
        for (context in contextList) {
            builder.context(context.id, context.priority, context.enabledByDefault, context.predicate)
        }
        for (action in actionList) {
            builder.addAction(action.id)
            for (scoped in action.bindings) {
                builder.bind(
                    context = scoped.contextId,
                    action = action.id,
                    control = scoped.binding.control,
                    scale = scoped.binding.scale,
                    deadZone = scoped.binding.deadZone,
                    invert = scoped.binding.invert,
                    slot = scoped.binding.slot,
                    kind = scoped.binding.kind,
                )
            }
            for (scoped in action.chords) {
                builder.bindChord(
                    context = scoped.contextId,
                    action = action.id,
                    first = scoped.binding.chord.first,
                    second = scoped.binding.chord.second,
                    scale = scoped.binding.scale,
                    invert = scoped.binding.invert,
                )
            }
            for (scoped in action.chordSpecs) {
                builder.bindChordSpec(
                    context = scoped.contextId,
                    action = action.id,
                    spec = scoped.binding.chordSpec,
                    scale = scoped.binding.scale,
                    invert = scoped.binding.invert,
                )
            }
        }
        return builder
    }

    /**
     * Statically detectable binding conflicts, in deterministic order.
     *
     * Contexts are visited in the same order as [contexts] (descending priority, then id); within
     * one context, findings are sorted by kind, then controls, then actions, so the result never
     * depends on binding registration order.
     *
     * A control bound to the same action with several sensitivity variants is not a conflict, and
     * a control used in several contexts is not a conflict either: context priority decides
     * visibility. [InputConflictKind.AMBIGUOUS_CONTROL] applies to button controls only; axis
     * controls are exempt because dual-rail setups (one axis, opposite inversions, several
     * actions) are a supported pattern whose contributions the resolver combines by value.
     *
     * Conflicts describe a mapping smell, not a resolution failure: [InputActions.update] still
     * produces deterministic results for every map. Rebinding UIs should call this before applying
     * user changes; see [InputProfile.applyTo] for automatic conflict resolution.
     */
    fun findConflicts(): List<InputConflict> {
        val conflicts = ArrayList<InputConflict>()
        for (context in sortedContexts) {
            findContextConflicts(context.id, conflicts)
        }
        return immutableList(conflicts)
    }

    private fun findContextConflicts(contextId: String, out: MutableList<InputConflict>) {
        val contextConflicts = ArrayList<InputConflict>()

        // Ambiguity is only reported for button controls. An axis control may legitimately feed
        // several actions in one context: the default map drives move_forward and move_backward
        // from the same stick axis with opposite inversion, and the resolver combines their
        // contributions by value. Flagging such dual-rail setups would break working maps and
        // destructive profile merges, so axes are deliberately exempt here.
        val actionsByControl = LinkedHashMap<InputControl, LinkedHashSet<ActionId>>()
        for (entry in bindingsByContext[contextId].orEmpty()) {
            if (!entry.binding.control.isButton) continue
            actionsByControl.getOrPut(entry.binding.control) { LinkedHashSet() }.add(entry.action)
        }
        for ((control, actions) in actionsByControl) {
            if (actions.size > 1) {
                contextConflicts += InputConflict(
                    kind = InputConflictKind.AMBIGUOUS_CONTROL,
                    contextId = contextId,
                    controls = listOf(control),
                    actions = actions.sorted(),
                )
            }
        }

        // Overlap is grouped by the exact set of control stableIds, so a binary chord and an
        // equal two-control spec without a primary conflict with each other as well.
        val chordsByControlSet = LinkedHashMap<String, MutableList<Pair<List<InputControl>, ActionId>>>()
        for (entry in chordsByContext[contextId].orEmpty()) {
            val first = entry.binding.chord.first
            val second = entry.binding.chord.second
            val key = if (first.stableId <= second.stableId) {
                "${first.stableId}+${second.stableId}"
            } else {
                "${second.stableId}+${first.stableId}"
            }
            chordsByControlSet.getOrPut(key) { ArrayList() }
                .add(listOf(first, second) to entry.action)
        }
        for (entry in chordSpecsByContext[contextId].orEmpty()) {
            val controls = entry.binding.chordSpec.controls.sorted()
            val key = controls.joinToString("+") { it.stableId }
            chordsByControlSet.getOrPut(key) { ArrayList() }
                .add(controls to entry.action)
        }
        for ((_, entries) in chordsByControlSet) {
            if (entries.size > 1) {
                contextConflicts += InputConflict(
                    kind = InputConflictKind.CHORD_OVERLAP,
                    contextId = contextId,
                    controls = entries[0].first,
                    actions = entries.map { it.second }.sorted(),
                )
            }
        }

        // Canonical order within one context: kind, then controls, then actions, so the result
        // never depends on binding registration order.
        out += contextConflicts.sortedWith(CONFLICT_ORDER)
    }

    internal fun bindingsInContext(contextId: String): List<ContextActionBinding> =
        bindingsByContext[contextId] ?: emptyList()

    internal fun chordsInContext(contextId: String): List<ContextActionChord> =
        chordsByContext[contextId] ?: emptyList()

    internal fun chordSpecsInContext(contextId: String): List<ContextActionChordSpec> =
        chordSpecsByContext[contextId] ?: emptyList()

    internal fun controlsInContext(contextId: String): Set<InputControl> =
        controlsByContext[contextId] ?: emptySet()

    internal fun hasAction(id: ActionId): Boolean = actionsById.containsKey(id)

    class Builder {
        private val contexts = LinkedHashMap<String, InputContext>()
        private val actions = LinkedHashMap<ActionId, MutableAction>()

        /**
         * Adds a context. A repeated id is rejected with [InputErrorCode.DUPLICATE_CONTEXT].
         *
         * [predicate] is an optional runtime activation rule evaluated on every update; see
         * [InputContext.predicate]. It is not part of the JSON schema.
         */
        fun context(
            id: String,
            priority: Int = InputContext.GAMEPLAY_PRIORITY,
            enabledByDefault: Boolean = true,
            predicate: ((InputFrame) -> Boolean)? = null,
        ): Builder {
            val context = InputContext(id, priority, enabledByDefault, predicate)
            if (contexts.containsKey(context.id)) {
                inputFailure(
                    InputErrorCode.DUPLICATE_CONTEXT,
                    "Context '${context.id}' is already registered",
                )
            }
            contexts[context.id] = context
            return this
        }

        /** Adds an action. A repeated id is rejected with [InputErrorCode.DUPLICATE_ACTION]. */
        fun addAction(id: ActionId): Builder {
            if (actions.containsKey(id)) {
                inputFailure(
                    InputErrorCode.DUPLICATE_ACTION,
                    "Action '$id' is already registered",
                )
            }
            actions[id] = MutableAction(id)
            return this
        }

        fun addAction(id: String): Builder = addAction(ActionId(id))

        /**
         * Binds [control] to [action] inside [context].
         *
         * The action must already be added. The context may be added later but must exist at
         * [build]. The exact same context/control/scale/dead-zone/inversion/ramp tuple is rejected
         * with [InputErrorCode.DUPLICATE_BINDING]; [slot] and [kind] are labels, not part of that
         * tuple, so the same functional binding cannot be registered twice under different slots.
         */
        fun bind(
            context: String,
            action: ActionId,
            control: InputControl,
            scale: Float = 1f,
            deadZone: Float = 0f,
            invert: Boolean = false,
            slot: BindingSlot = BindingSlot.PRIMARY,
            kind: BindingKind = BindingKind.ASSIGNABLE,
            ramp: Float? = null,
        ): Builder {
            val target = actions[action]
                ?: inputFailure(
                    InputErrorCode.UNKNOWN_ACTION,
                    "Cannot bind control '$control' to unknown action '$action'",
                )
            val binding = ActionBinding(control, scale, deadZone, invert, slot, kind, ramp)
            val key = BindingKey(context, control, scale, deadZone, invert, ramp)
            if (!target.bindingKeys.add(key)) {
                inputFailure(
                    InputErrorCode.DUPLICATE_BINDING,
                    "Binding for '$control' in context '$context' on action '$action' is duplicated",
                )
            }
            target.bindings += ScopedBinding(context, binding)
            return this
        }

        fun bind(
            context: String,
            action: String,
            control: InputControl,
            scale: Float = 1f,
            deadZone: Float = 0f,
            invert: Boolean = false,
            slot: BindingSlot = BindingSlot.PRIMARY,
            kind: BindingKind = BindingKind.ASSIGNABLE,
            ramp: Float? = null,
        ): Builder =
            bind(context, ActionId(action), control, scale, deadZone, invert, slot, kind, ramp)

        /**
         * Binds the two-button [first]+[second] chord to [action] inside [context].
         *
         * Order does not matter: [Chord.of] canonicalizes it. Duplicate chords in one context are
         * rejected with [InputErrorCode.DUPLICATE_BINDING].
         */
        fun bindChord(
            context: String,
            action: ActionId,
            first: InputControl,
            second: InputControl,
            scale: Float = 1f,
            invert: Boolean = false,
        ): Builder {
            val target = actions[action]
                ?: inputFailure(
                    InputErrorCode.UNKNOWN_ACTION,
                    "Cannot bind a chord to unknown action '$action'",
                )
            val binding = ChordBinding(Chord.of(first, second), scale, invert)
            val key = ChordKey(
                contextId = context,
                controlIds = listOf(first.stableId, second.stableId).sorted(),
                scale = scale,
                invert = invert,
                primaryId = null,
            )
            if (!target.chordKeys.add(key)) {
                inputFailure(
                    InputErrorCode.DUPLICATE_BINDING,
                    "Chord '${binding.chord.first}+${binding.chord.second}' in context '$context' " +
                        "on action '$action' is duplicated",
                )
            }
            target.chords += ScopedChordBinding(context, binding)
            return this
        }

        fun bindChord(
            context: String,
            action: String,
            first: InputControl,
            second: InputControl,
            scale: Float = 1f,
            invert: Boolean = false,
        ): Builder = bindChord(context, ActionId(action), first, second, scale, invert)

        /**
         * Binds the N-ary [spec] chord spec to [action] inside [context].
         *
         * The spec is validated by [ChordSpec] itself (at least two distinct button controls,
         * optional [ChordSpec.primary] member of the set). Duplicates are detected on the sorted
         * control stableId set plus the primary id, so a binary chord and an equal two-control
         * spec without a primary collide with [InputErrorCode.DUPLICATE_BINDING].
         */
        fun bindChordSpec(
            context: String,
            action: ActionId,
            spec: ChordSpec,
            scale: Float = 1f,
            invert: Boolean = false,
        ): Builder {
            val target = actions[action]
                ?: inputFailure(
                    InputErrorCode.UNKNOWN_ACTION,
                    "Cannot bind a chord spec to unknown action '$action'",
                )
            val binding = ChordSpecBinding(spec, scale, invert)
            val key = ChordKey(
                contextId = context,
                controlIds = binding.chordSpec.controls.map { it.stableId }.sorted(),
                scale = scale,
                invert = invert,
                primaryId = binding.chordSpec.primary?.stableId,
            )
            if (!target.chordKeys.add(key)) {
                val label = binding.chordSpec.controls.joinToString("+") +
                    (binding.chordSpec.primary?.let { " (primary: $it)" } ?: "")
                inputFailure(
                    InputErrorCode.DUPLICATE_BINDING,
                    "Chord spec '$label' in context '$context' on action '$action' is duplicated",
                )
            }
            target.chordSpecs += ScopedChordSpecBinding(context, binding)
            return this
        }

        fun bindChordSpec(
            context: String,
            action: String,
            spec: ChordSpec,
            scale: Float = 1f,
            invert: Boolean = false,
        ): Builder = bindChordSpec(context, ActionId(action), spec, scale, invert)

        /**
         * Validates and freezes the map. No action, context or binding is added if validation fails.
         */
        fun build(): InputMap {
            val contextList = ArrayList(contexts.values)
            val actionList = actions.values.map { action ->
                ActionDefinition(
                    id = action.id,
                    bindings = action.bindings,
                    chords = action.chords,
                    chordSpecs = action.chordSpecs,
                )
            }
            return InputMap(immutableList(actionList), immutableList(contextList))
        }
    }

    companion object {
        fun builder(): Builder = Builder()

        /** Builds an immutable map from validated canonical config. */
        fun fromConfig(config: InputMapConfig): InputMap = config.toInputMap()

        private val CONFLICT_ORDER: Comparator<InputConflict> = compareBy(
            { it.kind },
            { it.controls.joinToString("+") { control -> control.stableId } },
            { it.actions.joinToString(",") { action -> action.name } },
        )
    }
}

private fun <V> freeze(source: Map<String, MutableList<V>>): Map<String, List<V>> =
    immutableMap(source.mapValues { immutableList(it.value) })

private data class BindingKey(
    val contextId: String,
    val control: InputControl,
    val scale: Float,
    val deadZone: Float,
    val invert: Boolean,
    val ramp: Float?,
)

/**
 * Duplicate-detection key shared by binary chords and chord specs. [controlIds] are sorted
 * [InputControl.stableId]s, so `bindChord(a, b)` and an equal two-control spec without a primary
 * collide; [primaryId] distinguishes specs that differ only by their trigger control.
 */
private data class ChordKey(
    val contextId: String,
    val controlIds: List<String>,
    val scale: Float,
    val invert: Boolean,
    val primaryId: String?,
)

private class MutableAction(val id: ActionId) {
    val bindings = ArrayList<ScopedBinding>()
    val chords = ArrayList<ScopedChordBinding>()
    val chordSpecs = ArrayList<ScopedChordSpecBinding>()
    val bindingKeys = HashSet<BindingKey>()
    val chordKeys = HashSet<ChordKey>()
}

internal data class ContextActionBinding(
    val action: ActionId,
    val binding: ActionBinding,
)

internal data class ContextActionChord(
    val action: ActionId,
    val binding: ChordBinding,
)

internal data class ContextActionChordSpec(
    val action: ActionId,
    val binding: ChordSpecBinding,
)

/**
 * Configuration of one action: its id and every binding/chord/chord-spec, grouped by context.
 * Instances are immutable and only created by [InputMap].
 */
class ActionDefinition internal constructor(
    val id: ActionId,
    bindings: List<ScopedBinding>,
    chords: List<ScopedChordBinding>,
    chordSpecs: List<ScopedChordSpecBinding>,
) {
    private val scopedBindings: List<ScopedBinding> = immutableList(bindings)
    private val scopedChords: List<ScopedChordBinding> = immutableList(chords)
    private val scopedChordSpecs: List<ScopedChordSpecBinding> = immutableList(chordSpecs)

    /** All bindings in registration order. */
    val bindings: List<ScopedBinding> get() = scopedBindings

    /** All binary chords in registration order. */
    val chords: List<ScopedChordBinding> get() = scopedChords

    /** All chord specs in registration order. */
    val chordSpecs: List<ScopedChordSpecBinding> get() = scopedChordSpecs

    /** Bindings registered for one context, in registration order. */
    fun bindingsIn(contextId: String): List<ActionBinding> =
        immutableList(scopedBindings.asSequence().filter { it.contextId == contextId }.map { it.binding }.toList())
}
