package org.oncraft.input

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * Versioned, human-editable JSON representation of an [InputMap].
 *
 * The canonical `oncraft.input-map` v4 schema is intentionally small:
 *
 * ```json
 * {
 *   "format": "oncraft.input-map",
 *   "version": 4,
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
 * Supported binding devices are `key`, `physicalKey`, `mouseButton`, `gamepadButton`,
 * `gamepadAxis` and `gamepadStick`. A stick binding also needs `axis` (`X` or `Y`). A
 * `physicalKey` uses a W3C `KeyboardEvent.code` value (for example `KeyW`) and is
 * layout-independent. Bindings carry optional `scale`, `deadZone`, `invert` and `ramp` fields
 * with the same validation as [ActionBinding], plus optional `slot` (`PRIMARY`, `SECONDARY`,
 * `GAMEPAD`) and `kind` (`ASSIGNABLE`, `FIXED`, `HIDDEN`) metadata fields introduced in v2;
 * see [BindingSlot] and [BindingKind].
 *
 * Version 1 documents remain readable: they are treated as later versions with `slot = PRIMARY`
 * and `kind = ASSIGNABLE` for every binding. Written documents always carry the current
 * [VERSION]; `slot`/`kind` fields are omitted when they hold their defaults, and `chords`/
 * `chordSpecs` when empty, so v1/v2/v3 documents without optional extensions are byte-for-byte
 * identical. Version 4 adds `physicalKey` bindings and the optional `ramp` field; older readers
 * reject it rather than silently dropping the control.
 *
 * Chords are not part of the shared schema. This implementation represents them in optional
 * per-action `chords` (two-button) and `chordSpecs` (N-ary, with optional `primary` trigger)
 * arrays that are emitted only when an action actually uses them. Maps without chords are
 * byte-for-byte the shared schema. Native adapters that ignore unknown fields can safely load
 * documents that use chords; see `docs/INPUT-MAP.md`.
 *
 * Ordering is canonical and independent of input order:
 * - contexts by descending priority, then id;
 * - actions by id;
 * - bindings by control `stableId`, context, scale, dead zone and inversion;
 * - chords by both control `stableId`s, context, scale and inversion;
 * - chord specs by sorted control `stableId`s, primary `stableId`, context, scale and inversion;
 *   control order inside a spec is normalized to `stableId` as well.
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
                    chordSpecs = action.chordSpecs
                        .sortedWith(CHORD_SPEC_ORDER)
                        .map { spec ->
                            spec.copy(
                                controls = spec.controls
                                    .sortedWith(compareBy { it.safeSortKey() }),
                            )
                        },
                )
            },
    )

    /**
     * Validates the full document and returns this instance.
     *
     * Duplicate contexts/actions/bindings/chords/chord-specs, unknown contexts, malformed controls
     * and invalid scale/dead-zone values fail with a stable [InputException] code. Format and version
     * are checked first.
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

            // Duplicate detection is unified across binary chords and chord specs: the key is
            // the sorted control stableId set plus the primary id, so a two-control spec without
            // a primary collides with the equal binary chord of the same action.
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
                    controlIds = listOf(
                        binding.chord.first.stableId,
                        binding.chord.second.stableId,
                    ).sorted(),
                    scale = binding.scale,
                    invert = binding.invert,
                    primaryId = null,
                )
                if (!chordTuples.add(tuple)) {
                    inputFailure(
                        InputErrorCode.DUPLICATE_BINDING,
                        "Chord '${binding.chord.first}+${binding.chord.second}' in context " +
                            "'${chordConfig.context}' on action '$actionId' is duplicated",
                    )
                }
            }
            for (specConfig in actionConfig.chordSpecs) {
                if (specConfig.context !in contextIds) {
                    inputFailure(
                        InputErrorCode.UNKNOWN_CONTEXT,
                        "Action '$actionId' has a chord spec in unknown context '${specConfig.context}'",
                    )
                }
                val binding = specConfig.toBinding()
                val spec = binding.chordSpec
                val tuple = ChordTuple(
                    context = specConfig.context,
                    controlIds = spec.controls.map { it.stableId }.sorted(),
                    scale = binding.scale,
                    invert = binding.invert,
                    primaryId = spec.primary?.stableId,
                )
                if (!chordTuples.add(tuple)) {
                    val label = spec.controls.joinToString("+") +
                        (spec.primary?.let { " (primary: $it)" } ?: "")
                    inputFailure(
                        InputErrorCode.DUPLICATE_BINDING,
                        "Chord spec '$label' in context '${specConfig.context}' on action " +
                            "'$actionId' is duplicated",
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
                    ramp = binding.ramp,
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
        for (action in canonical.actions) {
            for (spec in action.chordSpecs) {
                builder.bindChordSpec(
                    context = spec.context,
                    action = action.id,
                    spec = spec.toBinding().chordSpec,
                    scale = spec.scale,
                    invert = spec.invert,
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
        const val VERSION: Int = 4

        /**
         * Schema versions this build can read. Version 1 documents are accepted and treated as
         * current with default `slot`/`kind` values; version 2 adds the `slot`/`kind` metadata;
         * version 3 adds the optional `chordSpecs` array; version 4 adds `physicalKey` controls
         * and the optional `ramp` field. There is no other migration path.
         */
        val SUPPORTED_VERSIONS: Set<Int> = setOf(1, 2, 3, 4)

        /** Empty-but-valid document with no contexts or actions. */
        val EMPTY: InputMapConfig = InputMapConfig()

        /** Captures an [InputMap] in the canonical v3 representation. */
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
                    chordSpecs = definition.chordSpecs.map { scoped ->
                        InputChordSpecConfig.from(scoped.contextId, scoped.binding)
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

/** One action and its bindings/chords/chord-specs in the input-map JSON. */
@JsonPropertyOrder("id", "bindings", "chords", "chordSpecs")
data class InputActionConfig @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("bindings") val bindings: List<InputBindingConfig> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonProperty("chords")
    val chords: List<InputChordConfig> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonProperty("chordSpecs")
    val chordSpecs: List<InputChordSpecConfig> = emptyList(),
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
@JsonPropertyOrder("context", "device", "code", "name", "axis", "scale", "deadZone", "invert", "slot", "kind", "ramp")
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
    @JsonProperty("ramp") val ramp: Float? = null,
) {
    /** Resolved slot; a missing `slot` field means [BindingSlot.PRIMARY]. */
    @get:JsonIgnore
    val resolvedSlot: BindingSlot get() = slot ?: BindingSlot.PRIMARY

    /** Resolved kind; a missing `kind` field means [BindingKind.ASSIGNABLE]. */
    @get:JsonIgnore
    val resolvedKind: BindingKind get() = kind ?: BindingKind.ASSIGNABLE

    /** Converts this binding to a runtime control, validating device-specific fields. */
    fun toControl(): InputControl = InputControlConfig(device, code, name, axis).toControl()

    /** Converts this binding to the runtime tuple, including scale/dead-zone/ramp validation. */
    fun toBinding(): ActionBinding =
        ActionBinding(toControl(), scale, deadZone, invert, resolvedSlot, resolvedKind, ramp)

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
                ramp = binding.ramp,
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

/**
 * Optional chord-spec extension for the v3 input map.
 *
 * A chord spec is an N-ary combination of button controls held together (see [ChordSpec]); the
 * optional `primary` entry marks the control whose fresh press steers the action's press edge.
 * It is emitted only for actions that have one, so spec-free documents remain exactly the shared
 * schema. Duplicate detection is unified with [InputChordConfig]: a two-control spec without a
 * primary duplicates the equal binary chord.
 */
@JsonPropertyOrder("context", "controls", "primary", "scale", "invert")
data class InputChordSpecConfig @JsonCreator constructor(
    @JsonProperty("context") val context: String,
    @JsonProperty("controls") val controls: List<InputControlConfig>,
    @JsonProperty("primary") val primary: InputControlConfig? = null,
    @JsonProperty("scale") val scale: Float = 1f,
    @JsonProperty("invert") val invert: Boolean = false,
) {
    init {
        if (controls.isEmpty()) {
            inputFailure(
                InputErrorCode.INVALID_CHORD,
                "A chord spec needs at least two different button controls",
            )
        }
    }

    /** Converts this chord spec to the runtime tuple; [ChordSpec] validates the control set. */
    fun toBinding(): ChordSpecBinding = ChordSpecBinding(
        chordSpec = ChordSpec(
            controls = controls.map { it.toControl() },
            primary = primary?.toControl(),
        ),
        scale = scale,
        invert = invert,
    )

    companion object {
        /** Flattens a runtime chord spec into the optional JSON extension. */
        fun from(context: String, binding: ChordSpecBinding): InputChordSpecConfig =
            InputChordSpecConfig(
                context = context,
                controls = binding.chordSpec.controls.map { InputControlConfig.from(it) },
                primary = binding.chordSpec.primary?.let { InputControlConfig.from(it) },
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

        DEVICE_PHYSICAL_KEY -> {
            rejectExtra(name, "name")
            rejectExtra(axis, "axis")
            val keyCode = code ?: inputFailure(
                InputErrorCode.INVALID_BINDING,
                "Physical key binding requires a non-null 'code'",
            )
            buildControl { InputControl.PhysicalKey(keyCode) }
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
            "Unsupported input device '$device'; expected key, physicalKey, mouseButton, " +
                "gamepadButton, gamepadAxis or gamepadStick",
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
        const val DEVICE_PHYSICAL_KEY: String = "physicalKey"
        const val DEVICE_MOUSE_BUTTON: String = "mouseButton"
        const val DEVICE_GAMEPAD_BUTTON: String = "gamepadButton"
        const val DEVICE_GAMEPAD_AXIS: String = "gamepadAxis"
        const val DEVICE_GAMEPAD_STICK: String = "gamepadStick"

        /** Flattens a runtime control into its JSON representation. */
        fun from(control: InputControl): InputControlConfig = when (control) {
            is InputControl.Key -> InputControlConfig(DEVICE_KEY, code = control.code)
            is InputControl.PhysicalKey ->
                InputControlConfig(DEVICE_PHYSICAL_KEY, code = control.code)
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
    { it.ramp ?: 0f },
)

private val CHORD_ORDER: Comparator<InputChordConfig> = compareBy(
    { it.first.sortKey() },
    { it.second.sortKey() },
    { it.context },
    { it.scale },
    { it.invert },
)

private val CHORD_SPEC_ORDER: Comparator<InputChordSpecConfig> = compareBy(
    { it.controls.joinToString("+") { control -> control.safeSortKey() } },
    { it.primary?.safeSortKey() ?: "" },
    { it.context },
    { it.scale },
    { it.invert },
)

private fun InputBindingConfig.controlSortKey(): String = try {
    toControl().stableId
} catch (_: Exception) {
    "$device|${code.orEmpty()}|${name.orEmpty()}|${axis.orEmpty()}"
}

private fun InputControlConfig.sortKey(): String = safeSortKey()

/** [stableId] when the control parses, otherwise a deterministic raw-field fallback. */
private fun InputControlConfig.safeSortKey(): String = try {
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
    val controlIds: List<String>,
    val scale: Float,
    val invert: Boolean,
    val primaryId: String?,
)
