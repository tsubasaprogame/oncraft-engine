package org.oncraft.animation

/** Value type of an animation parameter. */
enum class AnimationParameterType {
    FLOAT,
    BOOL,
    STRING,
}

/**
 * A typed, immutable animation parameter value. [AnimationParameterSet] stores the current value of
 * every declared parameter; float values must be finite.
 */
sealed class AnimationParameterValue {
    abstract val type: AnimationParameterType

    data class FloatValue(val value: Float) : AnimationParameterValue() {
        init {
            if (!value.isFinite()) {
                throw AnimationException("Float animation parameter value must be finite, got $value")
            }
        }

        override val type: AnimationParameterType
            get() = AnimationParameterType.FLOAT
    }

    data class BoolValue(val value: Boolean) : AnimationParameterValue() {
        override val type: AnimationParameterType
            get() = AnimationParameterType.BOOL
    }

    data class StringValue(val value: String) : AnimationParameterValue() {
        override val type: AnimationParameterType
            get() = AnimationParameterType.STRING
    }
}

/**
 * Declaration of a typed animation parameter with its default value. Parameter names are unique
 * inside an [AnimationParameterSet].
 */
data class AnimationParameter(
    val name: String,
    val type: AnimationParameterType,
    val defaultValue: AnimationParameterValue,
) {
    init {
        if (name.isBlank()) {
            throw AnimationException("Animation parameter name must not be blank")
        }
        if (defaultValue.type != type) {
            throw AnimationException(
                "Animation parameter '$name' is declared $type but its default is ${defaultValue.type}",
            )
        }
    }

    companion object {
        fun float(name: String, default: Float = 0f): AnimationParameter =
            AnimationParameter(name, AnimationParameterType.FLOAT, AnimationParameterValue.FloatValue(default))

        fun bool(name: String, default: Boolean = false): AnimationParameter =
            AnimationParameter(name, AnimationParameterType.BOOL, AnimationParameterValue.BoolValue(default))

        fun string(name: String, default: String = ""): AnimationParameter =
            AnimationParameter(name, AnimationParameterType.STRING, AnimationParameterValue.StringValue(default))
    }
}

/**
 * A self-contained set of typed animation parameters. Every parameter is declared up front with a
 * default value; [set] only accepts declared names and the declared type. There is no global or
 * companion-object state, so two sets never influence each other.
 *
 * Typed getters throw [AnimationException] for unknown names or type mismatches. The `*OrNull`
 * lookups return `null` in those cases and are used by transition conditions, where missing
 * parameters must evaluate to `false` instead of failing at runtime.
 */
class AnimationParameterSet(
    parameters: List<AnimationParameter> = emptyList(),
) {
    /** Declarations in declaration order, including their default values. */
    val declarations: List<AnimationParameter> = parameters.toList()
    private val declarationsByName: Map<String, AnimationParameter>
    private val values: MutableMap<String, AnimationParameterValue>

    init {
        val byName = LinkedHashMap<String, AnimationParameter>(parameters.size)
        for (parameter in parameters) {
            if (byName.put(parameter.name, parameter) != null) {
                throw AnimationException("Duplicate animation parameter name '${parameter.name}'")
            }
        }
        declarationsByName = byName
        values = LinkedHashMap(parameters.size)
        for (parameter in parameters) {
            values[parameter.name] = parameter.defaultValue
        }
    }

    /** Declared names in declaration order. */
    val names: List<String>
        get() = declarationsByName.keys.toList()

    fun contains(name: String): Boolean = declarationsByName.containsKey(name)

    fun typeOf(name: String): AnimationParameterType? = declarationsByName[name]?.type

    fun setFloat(name: String, value: Float) {
        setValue(name, AnimationParameterValue.FloatValue(value), AnimationParameterType.FLOAT)
    }

    fun setBool(name: String, value: Boolean) {
        setValue(name, AnimationParameterValue.BoolValue(value), AnimationParameterType.BOOL)
    }

    fun setString(name: String, value: String) {
        setValue(name, AnimationParameterValue.StringValue(value), AnimationParameterType.STRING)
    }

    fun getFloat(name: String): Float {
        val value = valueOf(name, AnimationParameterType.FLOAT) as AnimationParameterValue.FloatValue
        return value.value
    }

    fun getBool(name: String): Boolean {
        val value = valueOf(name, AnimationParameterType.BOOL) as AnimationParameterValue.BoolValue
        return value.value
    }

    fun getString(name: String): String {
        val value = valueOf(name, AnimationParameterType.STRING) as AnimationParameterValue.StringValue
        return value.value
    }

    /** Returns the float value, or `null` for an unknown name or a non-float parameter. */
    fun floatOrNull(name: String): Float? = (values[name] as? AnimationParameterValue.FloatValue)?.value

    /** Returns the boolean value, or `null` for an unknown name or a non-boolean parameter. */
    fun boolOrNull(name: String): Boolean? = (values[name] as? AnimationParameterValue.BoolValue)?.value

    /** Returns the string value, or `null` for an unknown name or a non-string parameter. */
    fun stringOrNull(name: String): String? = (values[name] as? AnimationParameterValue.StringValue)?.value

    /** Restores every declared parameter to its default value. */
    fun reset() {
        for (declaration in declarations) {
            values[declaration.name] = declaration.defaultValue
        }
    }

    private fun setValue(name: String, value: AnimationParameterValue, expected: AnimationParameterType) {
        val declaration = declarationsByName[name] ?: throw missingParameter(name)
        if (declaration.type != expected) {
            throw AnimationException(
                "Animation parameter '$name' is declared ${declaration.type} and cannot be set from a $expected value",
            )
        }
        values[name] = value
    }

    private fun valueOf(name: String, expected: AnimationParameterType): AnimationParameterValue {
        val value = values[name] ?: throw missingParameter(name)
        if (value.type != expected) {
            throw AnimationException(
                "Animation parameter '$name' has type ${value.type}, not $expected",
            )
        }
        return value
    }

    private fun missingParameter(name: String): AnimationException =
        AnimationException("Animation parameter set has no parameter named '$name'")
}
