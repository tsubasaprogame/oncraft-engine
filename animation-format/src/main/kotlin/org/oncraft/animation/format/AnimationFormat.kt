package org.oncraft.animation.format

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * Version of the animation JSON document format.
 *
 * This is an input-asset format for skeletons and clips, not a game save. It is versioned
 * independently from `SaveFormat` and from the scene authoring format.
 */
object AnimationFormat {
    /** The only schema version this module reads and writes. */
    const val CURRENT_VERSION: Int = 1
}

/**
 * Explicit units declared by every v1 document.
 *
 * The animation core stores metres, seconds and radians. Declaring the units makes the JSON
 * self-describing and lets the reader reject documents authored for a different convention.
 */
@JsonPropertyOrder("length", "time", "angle")
data class AnimationUnits @JsonCreator constructor(
    @JsonProperty("length") val length: String = LENGTH,
    @JsonProperty("time") val time: String = TIME,
    @JsonProperty("angle") val angle: String = ANGLE,
) {
    companion object {
        const val LENGTH: String = "metres"
        const val TIME: String = "seconds"
        const val ANGLE: String = "radians"

        /** The units every v1 document must declare. */
        val CANONICAL: AnimationUnits = AnimationUnits()
    }
}

/**
 * Raised when an animation JSON document is malformed, has an unsupported schema version or units,
 * or violates a format-level constraint.
 *
 * Validation that already belongs to `:animation-core` (duplicate bone names, cycles, parent range,
 * key ordering, clip duration bounds, non-finite values) is left to the core types and surfaces as
 * [org.oncraft.animation.AnimationException].
 */
class AnimationFormatException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)
