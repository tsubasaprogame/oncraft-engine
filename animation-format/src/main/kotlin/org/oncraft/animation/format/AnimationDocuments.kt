package org.oncraft.animation.format

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * Versioned JSON representation of a [org.oncraft.animation.Skeleton].
 *
 * Bones are stored in their input order, because `parentIndex` refers to that order. Identity is
 * document metadata only: the runtime [org.oncraft.animation.Skeleton] has no id or name.
 */
@JsonPropertyOrder("schemaVersion", "id", "name", "units", "allowMultipleRoots", "bones")
data class SkeletonDocument @JsonCreator constructor(
    @JsonProperty("schemaVersion") val schemaVersion: Int,
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("units") val units: AnimationUnits,
    @JsonProperty("allowMultipleRoots") val allowMultipleRoots: Boolean,
    @JsonProperty("bones") val bones: List<BoneDocument>,
)

/** One bone in a [SkeletonDocument]. [parentIndex] is `-1` for a root. */
@JsonPropertyOrder("name", "parentIndex", "bindPose")
data class BoneDocument @JsonCreator constructor(
    @JsonProperty("name") val name: String,
    @JsonProperty("parentIndex") val parentIndex: Int,
    @JsonProperty("bindPose") val bindPose: TransformDocument,
)

/** A local bind transform in TRS form. */
@JsonPropertyOrder("translation", "rotation", "scale")
data class TransformDocument @JsonCreator constructor(
    @JsonProperty("translation") val translation: Vector3Document,
    @JsonProperty("rotation") val rotation: QuaternionDocument,
    @JsonProperty("scale") val scale: Vector3Document,
)

/** A vector with explicit components, in metres for translations and unitless for scale. */
@JsonPropertyOrder("x", "y", "z")
data class Vector3Document @JsonCreator constructor(
    @JsonProperty("x") val x: Float,
    @JsonProperty("y") val y: Float,
    @JsonProperty("z") val z: Float,
)

/** A quaternion in `(x, y, z, w)` layout. Values are preserved exactly as stored by the core. */
@JsonPropertyOrder("x", "y", "z", "w")
data class QuaternionDocument @JsonCreator constructor(
    @JsonProperty("x") val x: Float,
    @JsonProperty("y") val y: Float,
    @JsonProperty("z") val z: Float,
    @JsonProperty("w") val w: Float,
)

/**
 * Versioned JSON representation of an [org.oncraft.animation.AnimationClip].
 *
 * [channels] are written sorted by [ChannelDocument.boneIndex]; keys inside every track are written
 * in time order. The document does not embed a skeleton, so the reader cannot check bone indices
 * unless a skeleton is supplied.
 */
@JsonPropertyOrder("schemaVersion", "name", "durationSeconds", "units", "channels")
data class AnimationClipDocument @JsonCreator constructor(
    @JsonProperty("schemaVersion") val schemaVersion: Int,
    @JsonProperty("name") val name: String,
    @JsonProperty("durationSeconds") val durationSeconds: Float,
    @JsonProperty("units") val units: AnimationUnits,
    @JsonProperty("channels") val channels: List<ChannelDocument>,
)

/** Per-bone translation, rotation and scale tracks. Empty tracks fall back to the bind pose. */
@JsonPropertyOrder("boneIndex", "translation", "rotation", "scale")
data class ChannelDocument @JsonCreator constructor(
    @JsonProperty("boneIndex") val boneIndex: Int,
    @JsonProperty("translation") val translation: List<VectorKeyDocument>,
    @JsonProperty("rotation") val rotation: List<QuaternionKeyDocument>,
    @JsonProperty("scale") val scale: List<VectorKeyDocument>,
)

/** A vector key at [timeSeconds] (absolute seconds from the start of the clip). */
@JsonPropertyOrder("timeSeconds", "value")
data class VectorKeyDocument @JsonCreator constructor(
    @JsonProperty("timeSeconds") val timeSeconds: Float,
    @JsonProperty("value") val value: Vector3Document,
)

/** A quaternion key at [timeSeconds] (absolute seconds from the start of the clip). */
@JsonPropertyOrder("timeSeconds", "value")
data class QuaternionKeyDocument @JsonCreator constructor(
    @JsonProperty("timeSeconds") val timeSeconds: Float,
    @JsonProperty("value") val value: QuaternionDocument,
)
