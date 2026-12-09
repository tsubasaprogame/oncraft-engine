package org.oncraft.editor.prefab

import java.math.BigDecimal
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.prefab.PrefabIds
import org.oncraft.scene.prefab.PrefabInstanceSpec
import org.oncraft.scene.prefab.PrefabOverride
import org.oncraft.scene.prefab.ScenePrefab
import org.oncraft.scene.reflection.SceneInspector
import org.oncraft.scene.reflection.ScenePropertyDescriptor

/**
 * Textual input for one typed prefab value.
 *
 * Values stay as strings so a partially typed `-` or `1.` is not silently
 * converted to a different value. [x]/[y]/[z] are used by VECTOR3 parameters
 * and vector component overrides; [text] is used by every scalar type.
 */
data class PrefabValueInput(
    val text: String = "",
    val x: String = "",
    val y: String = "",
    val z: String = "",
) {
    fun axis(name: String): String = when (name) {
        "x" -> x
        "y" -> y
        "z" -> z
        else -> ""
    }

    fun withAxis(name: String, value: String): PrefabValueInput = when (name) {
        "x" -> copy(x = value)
        "y" -> copy(y = value)
        "z" -> copy(z = value)
        else -> this
    }

    companion object {
        fun scalar(value: String): PrefabValueInput = PrefabValueInput(text = value)

        fun vector(x: String, y: String, z: String): PrefabValueInput =
            PrefabValueInput(x = x, y = y, z = z)
    }
}

/** One local entity/component/property that can receive an explicit override. */
data class PrefabOverrideTarget(
    val entityId: String,
    val componentId: String,
    val propertyName: String,
) {
    /** Stable key used by form maps and Compose test tags. */
    val key: String get() = "$entityId/$componentId/$propertyName"
}

/** An optional component-property override; disabled rows do not reach the spec. */
data class PrefabOverrideInput(
    val target: PrefabOverrideTarget,
    val enabled: Boolean = false,
    val value: PrefabValueInput = PrefabValueInput(),
)

/** A validation problem tied to one form field key. */
data class PrefabFormIssue(
    val key: String,
    val message: String,
)

/**
 * The built command input, or the inline issues that prevent building it.
 *
 * [spec] is non-null only when [issues] is empty, so callers cannot insert a
 * partially parsed form by accident.
 */
data class PrefabInsertPlan(
    val spec: PrefabInstanceSpec?,
    val issues: List<PrefabFormIssue>,
) {
    val valid: Boolean get() = issues.isEmpty() && spec != null

    fun issue(key: String): String? = issues.firstOrNull { it.key == key }?.message
}

/**
 * Insert-time authoring form for one prefab instance.
 *
 * This is a pure, immutable model: it never writes a document and it does not
 * introduce a second override type. Parameters map to
 * [PrefabInstanceSpec.parameterValues], the root transform maps to
 * [PrefabInstanceSpec.transform], and enabled component rows map to the
 * existing [PrefabOverride]. [plan] performs all parsing/validation and is the
 * only place that builds a [PrefabInstanceSpec].
 */
data class PrefabInsertForm(
    val prefab: ScenePrefab,
    val instanceId: String,
    val parameters: Map<String, PrefabValueInput>,
    val position: PrefabValueInput,
    val rotation: PrefabValueInput,
    val scale: PrefabValueInput,
    val overrides: Map<PrefabOverrideTarget, PrefabOverrideInput>,
    /** Descriptors for [overrides], in deterministic exposed order. */
    val overrideFields: Map<PrefabOverrideTarget, ScenePropertyDescriptor>,
) {

    fun parameterInput(name: String): PrefabValueInput = parameters[name] ?: PrefabValueInput()

    fun transformInput(channel: String): PrefabValueInput = when (channel) {
        "position" -> position
        "rotation" -> rotation
        "scale" -> scale
        else -> PrefabValueInput()
    }

    fun overrideInput(target: PrefabOverrideTarget): PrefabOverrideInput =
        overrides[target] ?: PrefabOverrideInput(target)

    fun withInstanceId(value: String): PrefabInsertForm = copy(instanceId = value)

    fun withParameterText(name: String, text: String): PrefabInsertForm =
        copy(parameters = parameters + (name to parameterInput(name).copy(text = text)))

    fun withParameterBoolean(name: String, value: Boolean): PrefabInsertForm =
        withParameterText(name, value.toString())

    fun withParameterAxis(name: String, axis: String, text: String): PrefabInsertForm =
        copy(parameters = parameters + (name to parameterInput(name).withAxis(axis, text)))

    fun withTransformAxis(channel: String, axis: String, text: String): PrefabInsertForm =
        when (channel) {
            "position" -> copy(position = position.withAxis(axis, text))
            "rotation" -> copy(rotation = rotation.withAxis(axis, text))
            "scale" -> copy(scale = scale.withAxis(axis, text))
            else -> this
        }

    fun withOverrideEnabled(
        target: PrefabOverrideTarget,
        enabled: Boolean,
    ): PrefabInsertForm = copy(
        overrides = overrides + (target to overrideInput(target).copy(enabled = enabled)),
    )

    fun withOverrideText(
        target: PrefabOverrideTarget,
        text: String,
    ): PrefabInsertForm = copy(
        overrides = overrides + (
            target to overrideInput(target).copy(value = overrideInput(target).value.copy(text = text))
            ),
    )

    fun withOverrideBoolean(
        target: PrefabOverrideTarget,
        value: Boolean,
    ): PrefabInsertForm = withOverrideText(target, value.toString())

    fun withOverrideAxis(
        target: PrefabOverrideTarget,
        axis: String,
        text: String,
    ): PrefabInsertForm = copy(
        overrides = overrides + (
            target to overrideInput(target).copy(
                value = overrideInput(target).value.withAxis(axis, text),
            )
            ),
    )

    /** Rebuild every input from prefab defaults with [newInstanceId]. */
    fun reset(newInstanceId: String = instanceId): PrefabInsertForm =
        defaults(prefab, newInstanceId)

    /**
     * Parse the form and build one [PrefabInstanceSpec].
     *
     * [document] is used only for the duplicate/collision check; it is never
     * mutated. Parameter values equal to the prefab default are omitted so the
     * built spec stays minimal and deterministic.
     */
    fun plan(document: SceneDocument? = null): PrefabInsertPlan {
        val issues = LinkedHashMap<String, String>()
        fun issue(key: String, message: String) {
            issues.putIfAbsent(key, message)
        }

        val canonical = prefab.canonical()
        val instance = instanceId.trim()
        if (instance.isBlank()) {
            issue("instance", "prefab instance id must not be blank")
        }

        val parameterValues = LinkedHashMap<String, ScenePropertyValue>()
        canonical.parameters.forEach { parameter ->
            val input = parameterInput(parameter.name)
            if (parameter.type == SceneValueType.ASSET) return@forEach
            val value = parseValue(
                type = parameter.type,
                input = input,
                min = parameter.min,
                max = parameter.max,
                enumValues = parameter.enumValues,
                label = parameter.label.ifBlank { parameter.name },
                key = "param:${parameter.name}",
                issue = ::issue,
            ) ?: return@forEach
            if (value != parameter.defaultValue) parameterValues[parameter.name] = value
        }

        val transform = parseTransform(::issue)

        val builtOverrides = mutableListOf<PrefabOverride>()
        overrides@ for ((target, input) in overrides) {
            if (!input.enabled) continue
            val field = overrideFields[target] ?: continue
            val value = parseValue(
                type = field.type,
                input = input.value,
                min = field.min,
                max = field.max,
                enumValues = field.enumValues,
                label = "${target.componentId}.${target.propertyName}",
                key = "override:${target.key}",
                issue = ::issue,
            ) ?: continue@overrides
            builtOverrides += PrefabOverride(
                entityId = target.entityId,
                componentId = target.componentId,
                propertyName = target.propertyName,
                value = value,
            )
        }

        if (document != null && instance.isNotBlank()) {
            val collision = canonical.entities.firstOrNull { entity ->
                document.entity(PrefabIds.entityId(instance, entity.id)) != null
            }
            if (collision != null) {
                issue(
                    "instance",
                    "instance id '$instance' would create existing '" +
                        PrefabIds.entityId(instance, collision.id) + "'",
                )
            }
        }

        if (issues.isNotEmpty()) {
            return PrefabInsertPlan(
                spec = null,
                issues = issues.map { (key, message) -> PrefabFormIssue(key, message) },
            )
        }
        return PrefabInsertPlan(
            spec = PrefabInstanceSpec(
                instanceId = instance,
                transform = transform,
                parameterValues = parameterValues,
                overrides = builtOverrides,
            ),
            issues = emptyList(),
        )
    }

    private fun parseTransform(issue: (String, String) -> Unit): SceneTransform =
        SceneTransform(
            position = parseVector("position", position, "transform:position", issue),
            rotation = parseVector("rotation", rotation, "transform:rotation", issue),
            scale = parseVector("scale", scale, "transform:scale", issue),
        )

    private fun parseVector(
        channel: String,
        input: PrefabValueInput,
        key: String,
        issue: (String, String) -> Unit,
    ) = org.oncraft.scene.model.SceneVector3(
        parseFinite("$channel.x", input.x, key, issue),
        parseFinite("$channel.y", input.y, key, issue),
        parseFinite("$channel.z", input.z, key, issue),
    )

    private fun parseFinite(
        label: String,
        raw: String,
        key: String,
        issue: (String, String) -> Unit,
    ): Double {
        val value = raw.trim().toDoubleOrNull()
        if (value == null || !value.isFinite()) {
            issue(key, "$label must be a finite number")
            return 0.0
        }
        return value
    }

    private fun parseValue(
        type: SceneValueType,
        input: PrefabValueInput,
        min: Double?,
        max: Double?,
        enumValues: List<String>,
        label: String,
        key: String,
        issue: (String, String) -> Unit,
    ): ScenePropertyValue? = when (type) {
        SceneValueType.FLOAT -> {
            val number = input.text.trim().toDoubleOrNull()
            when {
                number == null || !number.isFinite() -> {
                    issue(key, "$label must be a finite number")
                    null
                }

                min != null && number < min -> {
                    issue(key, "$label must be >= ${formatNumber(min)}")
                    null
                }

                max != null && number > max -> {
                    issue(key, "$label must be <= ${formatNumber(max)}")
                    null
                }

                enumValues.isNotEmpty() && number.toString() !in enumValues -> {
                    issue(key, "$label must be one of ${enumValues.joinToString()}")
                    null
                }

                else -> ScenePropertyValue.float(number)
            }
        }

        SceneValueType.INT -> {
            val number = input.text.trim().toIntOrNull()
            when {
                number == null -> {
                    issue(key, "$label must be an integer")
                    null
                }

                min != null && number < min -> {
                    issue(key, "$label must be >= ${formatNumber(min)}")
                    null
                }

                max != null && number > max -> {
                    issue(key, "$label must be <= ${formatNumber(max)}")
                    null
                }

                enumValues.isNotEmpty() && number.toString() !in enumValues -> {
                    issue(key, "$label must be one of ${enumValues.joinToString()}")
                    null
                }

                else -> ScenePropertyValue.integer(number)
            }
        }

        SceneValueType.BOOL -> {
            val value = input.text.trim().lowercase()
            when (value) {
                "true" -> ScenePropertyValue.boolean(true)
                "false" -> ScenePropertyValue.boolean(false)
                else -> {
                    issue(key, "$label must be true or false")
                    null
                }
            }
        }

        SceneValueType.STRING -> {
            val value = input.text
            if (enumValues.isNotEmpty() && value !in enumValues) {
                issue(key, "$label must be one of ${enumValues.joinToString()}")
                null
            } else {
                ScenePropertyValue.string(value)
            }
        }

        SceneValueType.ENUM -> {
            val value = input.text.trim()
            if (value !in enumValues) {
                issue(key, "$label must be one of ${enumValues.joinToString()}")
                null
            } else {
                ScenePropertyValue.enumValue(value)
            }
        }

        SceneValueType.VECTOR3 -> {
            var valid = true
            val axes = listOf("x", "y", "z").map { axis ->
                val value = input.axis(axis).trim().toDoubleOrNull()
                if (value == null || !value.isFinite()) {
                    issue(key, "$label.$axis must be a finite number")
                    valid = false
                    0.0
                } else {
                    value
                }
            }
            if (!valid) {
                null
            } else if (min != null && axes.any { it < min }) {
                issue(key, "$label must be >= ${formatNumber(min)}")
                null
            } else if (max != null && axes.any { it > max }) {
                issue(key, "$label must be <= ${formatNumber(max)}")
                null
            } else {
                ScenePropertyValue.vector(axes[0], axes[1], axes[2])
            }
        }

        SceneValueType.ASSET -> {
            issue(key, "$label values are not editable in this form")
            null
        }
    }

    companion object {
        /**
         * Default instance id with all inputs at prefab defaults: parameters,
         * identity root transform and every component override disabled.
         */
        fun defaults(
            prefab: ScenePrefab,
            instanceId: String,
            inspector: SceneInspector = SceneInspector(),
        ): PrefabInsertForm {
            val canonical = prefab.canonical()
            val parameters = LinkedHashMap<String, PrefabValueInput>()
            canonical.parameters.forEach { parameter ->
                parameters[parameter.name] = inputFor(parameter.defaultValue, parameter.type)
            }
            val overrideFields = exposedOverrideFields(canonical, inspector)
            val overrides = LinkedHashMap<PrefabOverrideTarget, PrefabOverrideInput>()
            overrideFields.forEach { (target, field) ->
                val stored = canonical.entity(target.entityId)
                    ?.components?.get(target.componentId)
                    ?.properties?.get(target.propertyName)
                val fallback = field.defaultValue ?: defaultFor(field.type)
                overrides[target] = PrefabOverrideInput(
                    target = target,
                    enabled = false,
                    value = inputFor(stored ?: fallback, field.type),
                )
            }
            return PrefabInsertForm(
                prefab = canonical,
                instanceId = instanceId,
                parameters = parameters,
                position = PrefabValueInput.vector("0", "0", "0"),
                rotation = PrefabValueInput.vector("0", "0", "0"),
                scale = PrefabValueInput.vector("1", "1", "1"),
                overrides = overrides,
                overrideFields = overrideFields,
            )
        }

        /**
         * Writable fields the prefab exposes: targets of non-transform bindings
         * plus component properties stored on prefab entities. Every target must
         * have a writable inspector descriptor, so read-only/derived fields are
         * never offered.
         */
        fun exposedOverrideTargets(
            prefab: ScenePrefab,
            inspector: SceneInspector = SceneInspector(),
        ): List<PrefabOverrideTarget> = exposedOverrideFields(prefab.canonical(), inspector).keys.toList()

        private fun exposedOverrideFields(
            prefab: ScenePrefab,
            inspector: SceneInspector,
        ): Map<PrefabOverrideTarget, ScenePropertyDescriptor> {
            val targets = LinkedHashSet<PrefabOverrideTarget>()
            prefab.bindings.forEach { binding ->
                if (binding.isTransform) return@forEach
                if (prefab.entity(binding.entityId)?.component(binding.componentId) == null) return@forEach
                targets += PrefabOverrideTarget(
                    entityId = binding.entityId,
                    componentId = binding.componentId,
                    propertyName = binding.propertyName,
                )
            }
            prefab.entities.forEach { entity ->
                entity.components.toSortedMap().forEach { (componentId, component) ->
                    component.properties.keys.sorted().forEach { propertyName ->
                        targets += PrefabOverrideTarget(entity.id, componentId, propertyName)
                    }
                }
            }
            val fields = LinkedHashMap<PrefabOverrideTarget, ScenePropertyDescriptor>()
            targets.forEach { target ->
                val descriptor = inspector.field(target.componentId, target.propertyName)?.descriptor
                    ?: return@forEach
                if (descriptor.writable) fields[target] = descriptor
            }
            return fields
        }

        /** Locale-independent number text with no trailing `.0` or exponent. */
        fun formatNumber(value: Double): String {
            if (!value.isFinite()) return ""
            if (value == 0.0) return "0"
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
        }

        private fun inputFor(value: ScenePropertyValue, type: SceneValueType): PrefabValueInput =
            when (type) {
                SceneValueType.FLOAT -> PrefabValueInput.scalar(formatNumber(value.number ?: 0.0))
                SceneValueType.INT -> PrefabValueInput.scalar((value.integer ?: 0).toString())
                SceneValueType.BOOL -> PrefabValueInput.scalar((value.boolean == true).toString())
                SceneValueType.STRING, SceneValueType.ENUM ->
                    PrefabValueInput.scalar(value.text.orEmpty())
                SceneValueType.VECTOR3 -> value.vector?.let {
                    PrefabValueInput.vector(
                        formatNumber(it.x),
                        formatNumber(it.y),
                        formatNumber(it.z),
                    )
                } ?: PrefabValueInput.vector("0", "0", "0")

                SceneValueType.ASSET -> PrefabValueInput.scalar("")
            }

        private fun defaultFor(type: SceneValueType): ScenePropertyValue = when (type) {
            SceneValueType.FLOAT -> ScenePropertyValue.float(0.0)
            SceneValueType.INT -> ScenePropertyValue.integer(0)
            SceneValueType.BOOL -> ScenePropertyValue.boolean(false)
            SceneValueType.STRING -> ScenePropertyValue.string("")
            SceneValueType.ENUM -> ScenePropertyValue.enumValue("")
            SceneValueType.VECTOR3 -> ScenePropertyValue.vector(0.0, 0.0, 0.0)
            SceneValueType.ASSET -> ScenePropertyValue.asset(org.oncraft.core.asset.AssetRef())
        }
    }
}
