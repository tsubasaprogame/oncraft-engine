package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/** A double-precision vector used by the scene transform and colour properties. */
data class SceneVector3 @JsonCreator constructor(
    @JsonProperty("x") val x: Double = 0.0,
    @JsonProperty("y") val y: Double = 0.0,
    @JsonProperty("z") val z: Double = 0.0,
) {
    fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO: SceneVector3 = SceneVector3()
        val ONE: SceneVector3 = SceneVector3(1.0, 1.0, 1.0)
    }
}

/**
 * Local transform of a scene entity.
 *
 * Rotation is stored as Euler angles in degrees because that is what an
 * inspector edits and what the current authoring shell displays. Conversion to
 * quaternions, if needed, belongs to the runtime/render boundary, not to the
 * document format.
 */
data class SceneTransform @JsonCreator constructor(
    @JsonProperty("position") val position: SceneVector3 = SceneVector3.ZERO,
    @JsonProperty("rotation") val rotation: SceneVector3 = SceneVector3.ZERO,
    @JsonProperty("scale") val scale: SceneVector3 = SceneVector3.ONE,
) {
    fun isFinite(): Boolean =
        position.isFinite() && rotation.isFinite() && scale.isFinite()

    companion object {
        val IDENTITY: SceneTransform = SceneTransform()
    }
}
