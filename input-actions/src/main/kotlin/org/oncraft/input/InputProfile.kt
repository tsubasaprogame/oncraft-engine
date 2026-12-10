package org.oncraft.input

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.module.kotlin.readValue

/**
 * Versioned user overrides layered on top of a default [InputMapConfig].
 *
 * A profile is a sparse document: only actions the user explicitly changed are listed. An override
 * replaces the complete binding/chord set of one action; actions that are absent keep their default
 * bindings. Contexts always come from the default map, so a profile cannot silently change context
 * priorities or enablement.
 *
 * ```json
 * {
 *   "format": "oncraft.input-profile",
 *   "version": 1,
 *   "overrides": [
 *     {
 *       "id": "move_forward",
 *       "bindings": [{"context": "gameplay", "device": "key", "code": "Z"}]
 *     }
 *   ]
 * }
 * ```
 *
 * Unknown action ids are rejected when [applyTo] runs. A corrupt or outdated profile is expected to
 * be discarded by the caller ([InputSettingsStore] does this and keeps the default map).
 */
@JsonPropertyOrder("format", "version", "overrides")
data class InputProfile @JsonCreator constructor(
    @JsonProperty("format") val format: String = FORMAT,
    @JsonProperty("version") val version: Int = VERSION,
    @JsonProperty("overrides") val overrides: List<InputActionConfig> = emptyList(),
) {
    /** Returns a copy with overrides and their bindings in canonical order. */
    fun canonicalized(): InputProfile = copy(
        overrides = InputMapConfig(actions = overrides).canonicalized().actions,
    )

    /** Validates format, version, override ids, controls, scales and duplicate tuples. */
    fun validate(): InputProfile {
        if (format != FORMAT) {
            inputFailure(
                InputErrorCode.INVALID_CONFIG,
                "Expected profile format '$FORMAT', got '$format'",
            )
        }
        if (version != VERSION) {
            inputFailure(
                InputErrorCode.UNSUPPORTED_VERSION,
                "Unsupported input profile version $version; this build understands $VERSION",
            )
        }
        val contextIds = LinkedHashSet<String>()
        for (override in overrides) {
            for (binding in override.bindings) {
                contextIds += binding.context
            }
            for (chord in override.chords) {
                contextIds += chord.context
            }
        }
        InputMapConfig(
            contexts = contextIds.map { InputContextConfig(id = it) },
            actions = overrides,
        ).validate()
        return this
    }

    /**
     * Merges these overrides into [defaultConfig].
     *
     * Every override must name an action that exists in the default map; typos fail with
     * [InputErrorCode.UNKNOWN_ACTION] instead of silently adding phantom actions.
     */
    fun applyTo(defaultConfig: InputMapConfig): InputMapConfig {
        validate()
        val base = defaultConfig.canonicalized().validate()
        val overridesById = overrides.associateBy { it.id }
        val defaultIds = base.actions.map { it.id }.toSet()
        for (id in overridesById.keys) {
            if (id !in defaultIds) {
                inputFailure(
                    InputErrorCode.UNKNOWN_ACTION,
                    "Input profile overrides unknown action '$id'",
                )
            }
        }
        val merged = base.actions.map { action ->
            overridesById[action.id] ?: action
        }
        return base.copy(actions = merged).canonicalized().validate()
    }

    /** Serializes this profile as canonical JSON. */
    fun toJson(): String = writeProfile(this)

    companion object {
        /** Stable JSON format identifier. */
        const val FORMAT: String = "oncraft.input-profile"

        /** Current profile version. */
        const val VERSION: Int = 1

        /** Profile with no overrides; applying it returns the default map unchanged. */
        val EMPTY: InputProfile = InputProfile()

        /** Parses and validates profile JSON. Unknown fields are rejected. */
        fun fromJson(json: String): InputProfile {
            val parsed = try {
                InputMapJson.mapper.readValue<InputProfile>(json)
            } catch (e: InputException) {
                throw e
            } catch (e: Exception) {
                inputFailure(
                    InputErrorCode.INVALID_CONFIG,
                    "Cannot parse input profile JSON: ${e.message}",
                    e,
                )
            }
            return parsed.canonicalized().validate()
        }

        /**
         * Builds the minimal profile that turns [defaultConfig] into [currentConfig].
         *
         * Only action binding/chord changes are representable. Context priority/enablement changes
         * are ignored by design because profiles do not own contexts.
         */
        fun diff(defaultConfig: InputMapConfig, currentConfig: InputMapConfig): InputProfile {
            val base = defaultConfig.canonicalized().validate()
            val current = currentConfig.canonicalized().validate()
            val currentById = current.actions.associateBy { it.id }
            val overrides = base.actions.mapNotNull { baseAction ->
                val changed = currentById[baseAction.id]
                when {
                    changed == null -> InputActionConfig(
                        id = baseAction.id,
                        bindings = emptyList(),
                        chords = emptyList(),
                    )

                    changed.bindings == baseAction.bindings && changed.chords == baseAction.chords -> null
                    else -> changed
                }
            }
            return InputProfile(overrides = overrides).canonicalized().validate()
        }
    }
}

/**
 * Default map plus user overrides, or a remapped runtime map.
 *
 * [map] is rebuilt lazily from the merged config and is immutable. Use [withMap] after runtime
 * rebinding to capture only the actions that differ from the defaults.
 */
data class InputSettings(
    val defaultConfig: InputMapConfig,
    val profile: InputProfile = InputProfile.EMPTY,
) {
    /** Default config with the user overrides applied. */
    val activeConfig: InputMapConfig by lazy { profile.applyTo(defaultConfig) }

    /** Immutable runtime map built from [activeConfig]. */
    val map: InputMap by lazy { activeConfig.toInputMap() }

    /** Replaces the user overrides. */
    fun withProfile(profile: InputProfile): InputSettings =
        InputSettings(defaultConfig, profile)

    /** Captures [map] as a profile relative to [defaultConfig]. */
    fun withMap(map: InputMap): InputSettings =
        InputSettings(defaultConfig, InputProfile.diff(defaultConfig, map.toConfig()))

    /** Drops every user override and returns to the default map. */
    fun reset(): InputSettings = InputSettings(defaultConfig, InputProfile.EMPTY)

    /** Rebinds a control and persists only the resulting action-level change. */
    fun rebind(
        action: ActionId,
        context: String,
        oldControl: InputControl,
        newControl: InputControl,
        scale: Float? = null,
        deadZone: Float? = null,
        invert: Boolean? = null,
    ): InputSettings = withMap(
        map.rebind(action, context, oldControl, newControl, scale, deadZone, invert),
    )

    /** Adds a binding and captures the resulting action-level change. */
    fun addBinding(
        context: String,
        action: ActionId,
        control: InputControl,
        scale: Float = 1f,
        deadZone: Float = 0f,
        invert: Boolean = false,
    ): InputSettings = withMap(
        map.addBinding(context, action, control, scale, deadZone, invert),
    )

    /** Removes a binding and captures the resulting action-level change. */
    fun removeBinding(context: String, action: ActionId, control: InputControl): InputSettings =
        withMap(map.removeBinding(context, action, control))
}

private fun writeProfile(profile: InputProfile): String {
    val canonical = profile.canonicalized().validate()
    return InputMapJson.writeValue(canonical)
}
