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
    private val controlsByContext: Map<String, Set<InputControl>>
    private val allControls: List<InputControl>
    private val sortedActionIds: List<ActionId>
    private val sortedContexts: List<InputContext>

    init {
        val bindings = LinkedHashMap<String, MutableList<ContextActionBinding>>()
        val chords = LinkedHashMap<String, MutableList<ContextActionChord>>()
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
        }

        bindingsByContext = freeze(bindings)
        chordsByContext = freeze(chords)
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

    /** Every control referenced by a binding or chord, sorted by [InputControl.stableId]. */
    fun controls(): List<InputControl> = allControls

    /** Returns the action definition or `null`. */
    fun action(id: ActionId): ActionDefinition? = actionsById[id]

    /** Returns the context or `null`. */
    fun context(id: String): InputContext? = contextsById[id]

    /** Explicit immutable rebuild. The returned builder starts as a copy of this map. */
    fun toBuilder(): Builder {
        val builder = Builder()
        for (context in contextList) {
            builder.context(context.id, context.priority, context.enabledByDefault)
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
        }
        return builder
    }

    internal fun bindingsInContext(contextId: String): List<ContextActionBinding> =
        bindingsByContext[contextId] ?: emptyList()

    internal fun chordsInContext(contextId: String): List<ContextActionChord> =
        chordsByContext[contextId] ?: emptyList()

    internal fun controlsInContext(contextId: String): Set<InputControl> =
        controlsByContext[contextId] ?: emptySet()

    internal fun hasAction(id: ActionId): Boolean = actionsById.containsKey(id)

    class Builder {
        private val contexts = LinkedHashMap<String, InputContext>()
        private val actions = LinkedHashMap<ActionId, MutableAction>()

        /** Adds a context. A repeated id is rejected with [InputErrorCode.DUPLICATE_CONTEXT]. */
        fun context(
            id: String,
            priority: Int = InputContext.GAMEPLAY_PRIORITY,
            enabledByDefault: Boolean = true,
        ): Builder {
            val context = InputContext(id, priority, enabledByDefault)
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
         * [build]. The exact same context/control/scale/dead-zone/inversion tuple is rejected with
         * [InputErrorCode.DUPLICATE_BINDING].
         */
        fun bind(
            context: String,
            action: ActionId,
            control: InputControl,
            scale: Float = 1f,
            deadZone: Float = 0f,
            invert: Boolean = false,
        ): Builder {
            val target = actions[action]
                ?: inputFailure(
                    InputErrorCode.UNKNOWN_ACTION,
                    "Cannot bind control '$control' to unknown action '$action'",
                )
            val binding = ActionBinding(control, scale, deadZone, invert)
            val key = BindingKey(context, control, scale, deadZone, invert)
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
        ): Builder = bind(context, ActionId(action), control, scale, deadZone, invert)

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
                context,
                binding.chord.first.stableId,
                binding.chord.second.stableId,
                scale,
                invert,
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
         * Validates and freezes the map. No action, context or binding is added if validation fails.
         */
        fun build(): InputMap {
            val contextList = ArrayList(contexts.values)
            val actionList = actions.values.map { action ->
                ActionDefinition(
                    id = action.id,
                    bindings = action.bindings,
                    chords = action.chords,
                )
            }
            return InputMap(immutableList(actionList), immutableList(contextList))
        }
    }

    companion object {
        fun builder(): Builder = Builder()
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
)

private data class ChordKey(
    val contextId: String,
    val firstId: String,
    val secondId: String,
    val scale: Float,
    val invert: Boolean,
)

private class MutableAction(val id: ActionId) {
    val bindings = ArrayList<ScopedBinding>()
    val chords = ArrayList<ScopedChordBinding>()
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

/**
 * Configuration of one action: its id and every binding/chord, grouped by context.
 * Instances are immutable and only created by [InputMap].
 */
class ActionDefinition internal constructor(
    val id: ActionId,
    bindings: List<ScopedBinding>,
    chords: List<ScopedChordBinding>,
) {
    private val scopedBindings: List<ScopedBinding> = immutableList(bindings)
    private val scopedChords: List<ScopedChordBinding> = immutableList(chords)

    /** All bindings in registration order. */
    val bindings: List<ScopedBinding> get() = scopedBindings

    /** All chords in registration order. */
    val chords: List<ScopedChordBinding> get() = scopedChords

    /** Bindings registered for one context, in registration order. */
    fun bindingsIn(contextId: String): List<ActionBinding> =
        immutableList(scopedBindings.asSequence().filter { it.contextId == contextId }.map { it.binding }.toList())
}
