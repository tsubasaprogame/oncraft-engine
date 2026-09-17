package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty

enum class ParameterType {
    NUMBER, STRING, BOOLEAN
}

data class Parameter(
    @JsonProperty("id") val id: String,
    @JsonProperty("type") val type: ParameterType,
    @JsonProperty("initialValue") val initialValue: Any,
    @JsonProperty("critical") val critical: Boolean = false,
    @JsonProperty("minValue") val minValue: Double? = null,
    @JsonProperty("maxValue") val maxValue: Double? = null
) {
    init {
        require(id.isNotBlank()) { "Parameter id must not be blank" }
        require(minValue == null || maxValue == null || minValue <= maxValue) {
            "minValue must be <= maxValue"
        }
    }

    companion object {
        /**
         * Validates that initialValue matches the parameter type.
         * Throws [IllegalArgumentException] on mismatch.
         */
        fun validate(param: Parameter) {
            if (param.initialValue == null) {
                throw IllegalArgumentException("Parameter '${param.id}': initialValue must not be null")
            }
            when (param.type) {
                ParameterType.NUMBER -> {
                    if (param.initialValue !is Number) {
                        throw IllegalArgumentException(
                            "Parameter '${param.id}': initialValue must be a number, got ${param.initialValue.javaClass.simpleName}"
                        )
                    }
                }
                ParameterType.STRING -> {
                    if (param.initialValue !is String) {
                        throw IllegalArgumentException(
                            "Parameter '${param.id}': initialValue must be a string, got ${param.initialValue.javaClass.simpleName}"
                        )
                    }
                }
                ParameterType.BOOLEAN -> {
                    if (param.initialValue !is Boolean) {
                        throw IllegalArgumentException(
                            "Parameter '${param.id}': initialValue must be a boolean, got ${param.initialValue.javaClass.simpleName}"
                        )
                    }
                }
            }
        }
    }
}
