package org.oncraft.input

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * Versioned, human-editable JSON representation of an [InputMap].
 *
 * The canonical `oncraft.input-map` v2 schema is intentionally small:
 *
 * ```json
 * {
 *   "format": "oncraft.input-map",
 *   "version": 2,
 *   "contexts": [{"id": "gameplay", "priority": 100, "enabledByDefault": true}],
 *   "actions": [
 *     {
 *       "id": "move_forward",
 *       "bindings": [
 *         {"context": "gameplay", "device": "key", "code": "W"}
 *       ]
 *     }
 *   ]
 * }
 * ```
 *
 * Supported binding devices are `key`, `mouseButton`, `gamepadButton`, `gamepadAxis` and
 * `gamepadStick`. A stick binding also needs `axis` (`X` or `Y`). Bindings carry optional
 * `scale`, `deadZone` and `invert` fields with the same validation as [ActionBinding], plus
 * optional `slot` (`PRIMARY`, `SECONDARY`, `GAMEPAD`) and `kind` (`ASSIGNABLE`, `FIXED`,
 * `HIDDEN`) metadata fields introduced in v2; see [BindingSlot] and [BindingKind].
 *
 * Version 1 documents remain readable: they are treated as v2 with `slot = PRIMARY` and
 * `kind = ASSIGNABLE` for every binding. Written documents always carry the current
 * [VERSION]; `slot`/`kind` fields are omitted when they hold their defaults, so v2 documents
 * without metadata are byte-for-byte the v1 shape.
 *
 * Chords are not part of the shared schema. This implementation represents them in an optional
 * per-action `chords` array that is emitted only when the action actually has a chord. Maps without
 * chords (including `config/input-map.json`) are byte-for-byte the shared schema. Native adapters
 * that reject unknown fields can ignore documents that use chords; see `docs/INPUT-MAP.md`.
 *
 * Ordering is canonical and independent of input order:
 * - contexts by descending priority, then id;
 * - actions by id;
 * - bindings by control `stableId`, context, scale, dead zone and inversion;
 * - chords by both control `stableId`s, context, scale and inversion.
 */
@JsonPropertyOrder("format", "version", "contexts", "actions")
data class InputMapConfig @JsonCreator constructor(
    @JsonProperty("format") val format: String = FORMAT,
    @JsonProperty("version") val version: Int = VERSION,
    @JsonProperty("contexts") val contexts: List<InputContextConfig> = emptyList(),
    @JsonProperty("actions") val actions: List<InputActionConfig> = emptyList(),
) {
    /**
     * Returns a copy whose arrays and fields are in canonical order, with `slot`/`kind` normalized
     * to `null` whenever they hold their default value, so an explicit `"slot": "PRIMARY"` and an
     * omitted field serialize identically.
     */
    fun canonicalized(): InputMapConfig = copy(
        contexts = contexts.sortedWith(CONTEXT_ORDER),
        actions = actions
            .sortedBy { it.id }
            .map { action ->
                action.copy(
                    bindings = action.bindings
                        .sortedWith(BINDING_ORDER)
                        .map { binding ->
                            binding.copy(
                                slot = binding.slot?.takeIf { it != BindingSlot.PRIMARY },
                                kind = binding.kind?.takeIf { it != BindingKind.ASSIGNABLE },
                            )
                        },
                    chords = action.chords.sortedWith(CHORD_ORDER),
                )
            },
    )

    /**
     * Validates the full document and returns this instance.
     *
     * Duplicate contexts/actions/bindings/chords, unknown contexts, malformed controls and invalid
     * scale/dead-zone values fail with a stable [InputException] code. Format and version are checked
     * first.
     */
    fun validate(): InputMapConfig {
        if (format != FORMAT) {
            inputFailure(
                InputErrorCode.INVALID_CONFIG,
                "Expected format '$FORMAT', got '$format'",
            )
        }
        if (version !in SUPPORTED_VERSIONS) {
            inputFailure(
                InputErrorCode.UNSUPPORTED_VERSION,
                "Unsupported input map version $version; this build understands $SUPPORTED_VERSIONS",
            )
        }

        val contextIds = HashSet<String>()
        for (contextConfig in contexts) {
            val context = validateContext(contextConfig)
            if (!contextIds.add(context.id)) {
                inputFailure(
                    InputErrorCode.DUPLICATE_CONTEXT,
                    "Context '${context.id}' is declared more than once",
                )
            }
        }

        val actionIds = HashSet<ActionId>()
        for (actionConfig in actions) {
            val actionId = validateActionId(actionConfig.id)
            if (!actionIds.add(actionId)) {
                inputFailure(
                    InputErrorCode.DUPLICATE_ACTION,
                    "Action '$actionId' is declared more than once",
                )
            }

            val bindingTuples = HashSet<BindingTuple>()
            for (bindingConfig in actionConfig.bindings) {
                if (bindingConfig.context !in contextIds) {
                    inputFailure(
                        InputErrorCode.UNKNOWN_CONTEXT,
                        "Action '$actionId' is bound in unknown context '${bindingConfig.context}'",
                    )
                }
                val binding = bindingConfig.toBinding()
                val tuple = BindingTuple(
                    context = bindingConfig.context,
                    control = binding.control.stableId,
                    scale = binding.scale,
                    deadZone = binding.deadZone,
                    invert = binding.invert,
                )
                if (!bindingTuples.add(tuple)) {
                    inputFailure(
                        InputErrorCode.DUPLICATE_BINDING,
                        "Binding for '${binding.control}' in context '${bindingConfig.context}' " +
                            "on action '$actionId' is duplicated",
                    )
                }
            }

            val chordTuples = HashSet<ChordTuple>()
            for (chordConfig in actionConfig.chords) {
                if (chordConfig.context !in contextIds) {
                    inputFailure(
                        InputErrorCode.UNKNOWN_CONTEXT,
                        "Action '$actionId' has a chord in unknown context '${chordConfig.context}'",
                    )
                }
                val binding = chordConfig.toBinding()
                val tuple = ChordTuple(
                    context = chordConfig.context,
                    first = binding.chord.first.stableId,
                    second = binding.chord.second.stableId,
                    scale = binding.scale,
                    invert = binding.invert,
                )
                if (!chordTuples.add(tuple)) {
                    inputFailure(
                        InputErrorCode.DUPLICATE_BINDING,
                        "Chord '${binding.chord.first}+${binding.chord.second}' in context " +
                            "'${chordConfig.context}' on action '$actionId' is duplicated",
                    )
                }
            }
        }
        return this
    }

    /** Validates this document and builds an immutable [InputMap]. */
    fun toInputMap(): InputMap {
        val canonical = canonicalized().validate()
        val builder = InputMap.builder()
        for (context in canonical.contexts) {
            builder.context(context.id, context.priority, context.enabledByDefault)
        }
        for (action in canonical.actions) {
            builder.addAction(action.id)
            for (binding in action.bindings) {
                builder.bind(
                    context = binding.context,
                    action = action.id,
                    control = binding.toControl(),
                    scale = binding.scale,
                    deadZone = binding.deadZone,
                    invert = binding.invert,
                    slot = binding.resolvedSlot,
                    kind = binding.resolvedKind,
                )
            }
        }
        for (action in canonical.actions) {
            for (chord in action.chords) {
                builder.bindChord(
                    context = chord.context,
                    action = action.id,
                    first = chord.first.toControl(),
                    second = chord.second.toControl(),
                    scale = chord.scale,
                    invert = chord.invert,
                )
            }
        }
        return builder.build()
    }

    /** Serializes this document as canonical JSON. */
    fun toJson(): String = InputMapJson.write(this)

    /**
     * Statically detectable binding conflicts in this document; see [InputMap.findConflicts].
     *
     * The document is validated and built into an [InputMap] first, so malformed documents fail
     * with the usual configuration errors instead of reporting empty conflict lists.
     */
    fun findConflicts(): List<InputConflict> = toInputMap().findConflicts()

    companion object {
        /** Stable JSON format identifier. */
        const val FORMAT: String = "oncraft.input-map"

        /** Current schema version; written documents always carry it. */
        const val VERSION: Int = 2

        /**
         * Schema versions this build can read. Version 1 documents are accepted and treated as
         * version 2 with default `slot`/`kind` values; there is no other migration path.
         */
        val SUPPORTED_VERSIONS: Set<Int> = setOf(1, 2)

        /** Empty-but-valid document with no contexts or actions. */
        val EMPTY: InputMapConfig = InputMapConfig()

        /** Captures an [InputMap] in the canonical v2 representation. */
        fun from(map: InputMap): InputMapConfig {
            val contexts = map.contexts().map { context ->
                InputContextConfig(
                    id = context.id,
                    priority = context.priority,
                    enabledByDefault = context.enabledByDefault,
                )
            }
            val actions = map.actions().map { definition ->
                InputActionConfig(
                    id = definition.id.name,
                    bindings = definition.bindings.map { scoped ->
                        InputBindingConfig.from(scoped.contextId, scoped.binding)
                    },
                    chords = definition.chords.map { scoped ->
                        InputChordConfig.from(scoped.contextId, scoped.binding)
                    },
                )
            }
            return InputMapConfig(contexts = contexts, actions = actions).canonicalized()
        }

        /** Parses and validates canonical JSON. Unknown fields are rejected. */
        fun fromJson(json: String): InputMapConfig = InputMapJson.read(json)
    }
}

/** A context declaration in the input-map JSON. */
@JsonPropertyOrder("id", "priority", "enabledByDefault")
data class InputContextConfig @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("priority") val priority: Int = InputContext.GAMEPLAY_PRIORITY,
    @JsonProperty("enabledByDefault") val enabledByDefault: Boolean = true,
)

/** One action and its bindings/chords in the input-map JSON. */
@JsonPropertyOrder("id", "bindings", "chords")
data class InputActionConfig @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("bindings") val bindings: List<InputBindingConfig> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonProperty("chords")
    val chords: List<InputChordConfig> = emptyList(),
)

/**
 * One flattened binding in the shared schema.
 *
 * Only the fields relevant to [device] may be present. For example a key binding uses `code` and a
 * gamepad button binding uses `name`; supplying both is rejected instead of being silently ignored.
 *
 * `slot` and `kind` are optional v2 metadata. A missing (or `null`) `slot` means
 * [BindingSlot.PRIMARY]; a missing `kind` means [BindingKind.ASSIGNABLE]. They are labels for
 * settings UIs and reassignment policy, not part of the binding's function: duplicate detection
 * ignores them.
 */
@JsonPropertyOrder("context", "device", "code", "name", "axis", "scale", "deadZone", "invert", "slot", "kind")
@JsonInclude(JsonInclude.Include.NON_NULL)
data class InputBindingConfig @JsonCreator constructor(
    @JsonProperty("context") val context: String,
    @JsonProperty("device") val device: String,
    @JsonProperty("code") val code: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("axis") val axis: String? = null,
    @JsonProperty("scale") val scale: Float = 1f,
    @JsonProperty("deadZone") val deadZone: Float = 0f,
    @JsonProperty("invert") val invert: Boolean = false,
    @JsonProperty("slot") val slot: BindingSlot? = null,
    @JsonProperty("kind") val kind: BindingKind? = null,
) {
    /** Resolved slot; a missing `slot` field means [BindingSlot.PRIMARY]. */
    @get:JsonIgnore
    val resolvedSlot: BindingSlot get() = slot ?: BindingSlot.PRIMARY

    /** Resolved kind; a missing `kind` field means [BindingKind.ASSIGNABLE]. */
    @get:JsonIgnore
    val resolvedKind: BindingKind get() = kind ?: BindingKind.ASSIGNABLE

    /** Converts this binding to a runtime control, validating device-specific fields. */
    fun toControl(): InputControl = InputControlConfig(device, code, name, axis).toControl()

    /** Converts this binding to the runtime tuple, including scale/dead-zone validation. */
    fun toBinding(): ActionBinding =
        ActionBinding(toControl(), scale, deadZone, invert, resolvedSlot, resolvedKind)

    companion object {
        /** Flattens a runtime binding into the canonical shape, omitting default slot/kind. */
        fun from(context: String, binding: ActionBinding): InputBindingConfig {
            val control = InputControlConfig.from(binding.control)
            return InputBindingConfig(
                context = context,
                device = control.device,
                code = control.code,
                name = control.name,
                axis = control.axis,
                scale = binding.scale,
                deadZone = binding.deadZone,
                invert = binding.invert,
                slot = binding.slot.takeIf { it != BindingSlot.PRIMARY },
                kind = binding.kind.takeIf { it != BindingKind.ASSIGNABLE },
            )
        }
    }
}

/**
 * Optional chord extension for the v1 input map.
 *
 * A chord is two different button controls held together. It is emitted only for actions that have
 * one, so chord-free documents remain exactly the shared schema.
 */
@JsonPropertyOrder("context", "first", "second", "scale", "invert")
data class InputChordConfig @JsonCreator constructor(
    @JsonProperty("context") val context: String,
    @JsonProperty("first") val first: InputControlConfig,
    @JsonProperty("second") val second: InputControlConfig,
    @JsonProperty("scale") val scale: Float = 1f,
    @JsonProperty("invert") val invert: Boolean = false,
) {
    /** Converts this chord to the runtime tuple. */
    fun toBinding(): ChordBinding = ChordBinding(
        chord = Chord.of(first.toControl(), second.toControl()),
        scale = scale,
        invert = invert,
    )

    companion object {
        /** Flattens a runtime chord into the optional JSON extension. */
        fun from(context: String, binding: ChordBinding): InputChordConfig = InputChordConfig(
            context = context,
            first = InputControlConfig.from(binding.chord.first),
            second = InputControlConfig.from(binding.chord.second),
            scale = binding.scale,
            invert = binding.invert,
        )
    }
}

/** Device/code/name/axis triple used by the optional chord extension. */
@JsonPropertyOrder("device", "code", "name", "axis")
@JsonInclude(JsonInclude.Include.NON_NULL)
data class InputControlConfig @JsonCreator constructor(
    @JsonProperty("device") val device: String,
    @JsonProperty("code") val code: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("axis") val axis: String? = null,
) {
    /** Converts to a runtime [InputControl], rejecting inconsistent device fields. */
    fun toControl(): InputControl = when (device) {
        DEVICE_KEY -> {
            rejectExtra(name, "name")
            rejectExtra(axis, "axis")
            val keyCode = code ?: inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Key binding requires a non-null 'code'",
            )
            buildControl { InputControl.Key(keyCode) }
        }

        DEVICE_MOUSE_BUTTON -> {
            rejectExtra(code, "code")
            rejectExtra(axis, "axis")
            val buttonName = name ?: inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Mouse button binding requires a non-null 'name'",
            )
            buildControl { InputControl.MouseButton(buttonName) }
        }

        DEVICE_GAMEPAD_BUTTON -> {
            rejectExtra(code, "code")
            rejectExtra(axis, "axis")
            val buttonName = name ?: inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Gamepad button binding requires a non-null 'name'",
            )
            buildControl { InputControl.GamepadButton(buttonName) }
        }

        DEVICE_GAMEPAD_AXIS -> {
            rejectExtra(code, "code")
            rejectExtra(axis, "axis")
            val axisName = name ?: inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Gamepad axis binding requires a non-null 'name'",
            )
            buildControl { InputControl.GamepadAxis(axisName) }
        }

        DEVICE_GAMEPAD_STICK -> {
            rejectExtra(code, "code")
            val stickName = name ?: inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Gamepad stick binding requires a non-null 'name'",
            )
            val stickAxis = when (axis) {
                "X" -> StickAxis.X
                "Y" -> StickAxis.Y
                else -> inputFailure(
                    InputErrorCode.INVALID_BINDING,
                    "Gamepad stick binding requires 'axis' to be X or Y, got '$axis'",
                )
            }
            buildControl { InputControl.GamepadStick(stickName, stickAxis) }
        }

        else -> inputFailure(
            InputErrorCode.UNSUPPORTED_DEVICE,
            "Unsupported input device '$device'; expected key, mouseButton, gamepadButton, " +
                "gamepadAxis or gamepadStick",
        )
    }

    private fun rejectExtra(value: String?, field: String) {
        if (value != null) {
            inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Device '$device' does not accept a '$field' field",
            )
        }
    }

    private inline fun buildControl(block: () -> InputControl): InputControl =
        try {
            block()
        } catch (e: InputException) {
            throw e
        } catch (e: IllegalArgumentException) {
            inputFailure(
                InputErrorCode.INVALID_BINDING,
                e.message ?: "Invalid input control",
                e,
            )
        }

    companion object {
        const val DEVICE_KEY: String = "key"
        const val DEVICE_MOUSE_BUTTON: String = "mouseButton"
        const val DEVICE_GAMEPAD_BUTTON: String = "gamepadButton"
        const val DEVICE_GAMEPAD_AXIS: String = "gamepadAxis"
        const val DEVICE_GAMEPAD_STICK: String = "gamepadStick"

        /** Flattens a runtime control into its JSON representation. */
        fun from(control: InputControl): InputControlConfig = when (control) {
            is InputControl.Key -> InputControlConfig(DEVICE_KEY, code = control.code)
            is InputControl.MouseButton -> InputControlConfig(DEVICE_MOUSE_BUTTON, name = control.name)
            is InputControl.GamepadButton -> InputControlConfig(DEVICE_GAMEPAD_BUTTON, name = control.name)
            is InputControl.GamepadAxis -> InputControlConfig(DEVICE_GAMEPAD_AXIS, name = control.name)
            is InputControl.GamepadStick -> InputControlConfig(
                DEVICE_GAMEPAD_STICK,
                name = control.name,
                axis = control.axis.name,
            )
        }
    }
}

private val CONTEXT_ORDER: Comparator<InputContextConfig> =
    compareByDescending<InputContextConfig> { it.priority }.thenBy { it.id }

private val BINDING_ORDER: Comparator<InputBindingConfig> = compareBy(
    { it.controlSortKey() },
    { it.context },
    { it.scale },
    { it.deadZone },
    { it.invert },
)

private val CHORD_ORDER: Comparator<InputChordConfig> = compareBy(
    { it.first.sortKey() },
    { it.second.sortKey() },
    { it.context },
    { it.scale },
    { it.invert },
)

private fun InputBindingConfig.controlSortKey(): String = try {
    toControl().stableId
} catch (_: Exception) {
    "$device|${code.orEmpty()}|${name.orEmpty()}|${axis.orEmpty()}"
}

private fun InputControlConfig.sortKey(): String = try {
    toControl().stableId
} catch (_: Exception) {
    "$device|${code.orEmpty()}|${name.orEmpty()}|${axis.orEmpty()}"
}

private fun validateContext(config: InputContextConfig): InputContext = try {
    InputContext(config.id, config.priority, config.enabledByDefault)
} catch (e: IllegalArgumentException) {
    inputFailure(
        InputErrorCode.INVALID_CONTEXT,
        e.message ?: "Invalid context '${config.id}'",
        e,
    )
}

private fun validateActionId(value: String): ActionId = try {
    ActionId(value)
} catch (e: IllegalArgumentException) {
    inputFailure(
        InputErrorCode.INVALID_ACTION,
        e.message ?: "Invalid action id '$value'",
        e,
    )
}

private data class BindingTuple(
    val context: String,
    val control: String,
    val scale: Float,
    val deadZone: Float,
    val invert: Boolean,
)

private data class ChordTuple(
    val context: String,
    val first: String,
    val second: String,
    val scale: Float,
    val invert: Boolean,
)
