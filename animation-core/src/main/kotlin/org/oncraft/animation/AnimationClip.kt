package org.oncraft.animation

/** How clip sampling resolves times outside the clip range. */
enum class SamplingMode {
    /** Wrap the sample time into `[0, duration)` and interpolate across the clip seam. */
    LOOP,

    /** Clamp the sample time to `[0, duration]` and hold the first/last key. */
    CLAMP,
}

/** A scalar-time key holding a vector value. */
data class VectorKey(
    val timeSeconds: Float,
    val value: Vec3,
) {
    init {
        validateKeyTime(timeSeconds, "Vector")
    }
}

/** A scalar-time key holding a quaternion value. */
data class QuatKey(
    val timeSeconds: Float,
    val value: Quat,
) {
    init {
        validateKeyTime(timeSeconds, "Quat")
    }
}

/** Translation, rotation and scale tracks for one bone. Empty tracks fall back to the bind pose. */
data class BoneChannel(
    val boneIndex: Int,
    val translation: List<VectorKey> = emptyList(),
    val rotation: List<QuatKey> = emptyList(),
    val scale: List<VectorKey> = emptyList(),
) {
    init {
        if (boneIndex < 0) {
            throw AnimationException("Bone channel index must be >= 0, got $boneIndex")
        }
        if (translation.isEmpty() && rotation.isEmpty() && scale.isEmpty()) {
            throw AnimationException("Bone channel $boneIndex must contain at least one key")
        }
        validateSorted(translation.map { it.timeSeconds }, boneIndex, "translation")
        validateSorted(rotation.map { it.timeSeconds }, boneIndex, "rotation")
        validateSorted(scale.map { it.timeSeconds }, boneIndex, "scale")
    }
}

/**
 * A deterministic skeletal animation clip. Times are absolute seconds in `[0, durationSeconds]`.
 * Every channel stores strictly increasing key times; sampling uses binary search.
 */
class AnimationClip(
    val name: String,
    val durationSeconds: Float,
    channels: List<BoneChannel>,
) {
    val channels: List<BoneChannel> = channels.toList()

    private val channelByBone: Map<Int, BoneChannel>

    init {
        if (name.isBlank()) {
            throw AnimationException("Animation clip name must not be blank")
        }
        if (!durationSeconds.isFinite() || durationSeconds <= 0f) {
            throw AnimationException(
                "Animation clip '$name' duration must be finite and > 0 " +
                    "(zero-duration loops are not supported), got $durationSeconds",
            )
        }
        if (this.channels.isEmpty()) {
            throw AnimationException("Animation clip '$name' must contain at least one bone channel")
        }

        val byBone = LinkedHashMap<Int, BoneChannel>(this.channels.size)
        for (channel in this.channels) {
            if (byBone.put(channel.boneIndex, channel) != null) {
                throw AnimationException(
                    "Animation clip '$name' has duplicate channels for bone ${channel.boneIndex}",
                )
            }
            validateKeysWithinDuration(
                channel.translation.map { it.timeSeconds },
                channel.boneIndex,
                "translation",
            )
            validateKeysWithinDuration(
                channel.rotation.map { it.timeSeconds },
                channel.boneIndex,
                "rotation",
            )
            validateKeysWithinDuration(
                channel.scale.map { it.timeSeconds },
                channel.boneIndex,
                "scale",
            )
        }
        channelByBone = byBone
    }

    /** Fails when this clip references a bone index that [skeleton] does not contain. */
    fun validateFor(skeleton: Skeleton) {
        for (channel in channels) {
            if (channel.boneIndex !in skeleton.bones.indices) {
                throw AnimationException(
                    "Animation clip '$name' references bone index ${channel.boneIndex}, " +
                        "but the skeleton has ${skeleton.bones.size} bones",
                )
            }
        }
    }

    /**
     * Evaluates every bone's local transform at [timeSeconds]. Bones without a channel, and track
     * components without keys, use the bone's bind pose.
     */
    fun sampleLocal(
        skeleton: Skeleton,
        timeSeconds: Float,
        mode: SamplingMode,
    ): List<Transform> {
        validateFor(skeleton)
        val time = resolveTime(timeSeconds, mode)
        val result = ArrayList<Transform>(skeleton.bones.size)
        for (index in skeleton.bones.indices) {
            val bindPose = skeleton.bones[index].bindPose
            val channel = channelByBone[index]
            if (channel == null) {
                result.add(bindPose)
            } else {
                result.add(
                    Transform(
                        translation = if (channel.translation.isEmpty()) {
                            bindPose.translation
                        } else {
                            sampleVector(channel.translation, time, mode)
                        },
                        rotation = if (channel.rotation.isEmpty()) {
                            bindPose.rotation
                        } else {
                            sampleQuat(channel.rotation, time, mode)
                        },
                        scale = if (channel.scale.isEmpty()) {
                            bindPose.scale
                        } else {
                            sampleVector(channel.scale, time, mode)
                        },
                    ),
                )
            }
        }
        return result
    }

    /** Evaluates local transforms and composes them into a local + world [Pose]. */
    fun samplePose(
        skeleton: Skeleton,
        timeSeconds: Float,
        mode: SamplingMode,
    ): Pose = skeleton.composePose(sampleLocal(skeleton, timeSeconds, mode))

    private fun resolveTime(timeSeconds: Float, mode: SamplingMode): Float {
        if (!timeSeconds.isFinite()) {
            throw AnimationException("Animation sample time must be finite, got $timeSeconds")
        }
        return when (mode) {
            SamplingMode.CLAMP -> timeSeconds.coerceIn(0f, durationSeconds)
            SamplingMode.LOOP -> {
                var wrapped = timeSeconds % durationSeconds
                if (wrapped < 0f) {
                    wrapped += durationSeconds
                }
                if (wrapped >= durationSeconds) 0f else wrapped
            }
        }
    }

    private fun sampleVector(
        keys: List<VectorKey>,
        time: Float,
        mode: SamplingMode,
    ): Vec3 {
        if (keys.size == 1) return keys.first().value
        val first = keys.first()
        val last = keys.last()
        val wraps = mode == SamplingMode.LOOP && last.timeSeconds < durationSeconds

        if (time <= first.timeSeconds) {
            if (wraps) {
                val previousTime = last.timeSeconds - durationSeconds
                val span = first.timeSeconds - previousTime
                val alpha = if (span <= 0f) 0f else ((time - previousTime) / span).coerceIn(0f, 1f)
                return last.value.lerp(first.value, alpha)
            }
            return first.value
        }
        if (time >= last.timeSeconds) {
            if (wraps) {
                val nextTime = first.timeSeconds + durationSeconds
                val span = nextTime - last.timeSeconds
                val alpha = if (span <= 0f) 0f else ((time - last.timeSeconds) / span).coerceIn(0f, 1f)
                return last.value.lerp(first.value, alpha)
            }
            return last.value
        }

        val segment = vectorSegmentIndex(keys, time)
        val from = keys[segment]
        val to = keys[segment + 1]
        val span = to.timeSeconds - from.timeSeconds
        val alpha = if (span <= 0f) 0f else ((time - from.timeSeconds) / span).coerceIn(0f, 1f)
        return from.value.lerp(to.value, alpha)
    }

    private fun sampleQuat(
        keys: List<QuatKey>,
        time: Float,
        mode: SamplingMode,
    ): Quat {
        if (keys.size == 1) return keys.first().value
        val first = keys.first()
        val last = keys.last()
        val wraps = mode == SamplingMode.LOOP && last.timeSeconds < durationSeconds

        if (time <= first.timeSeconds) {
            if (wraps) {
                val previousTime = last.timeSeconds - durationSeconds
                val span = first.timeSeconds - previousTime
                val alpha = if (span <= 0f) 0f else ((time - previousTime) / span).coerceIn(0f, 1f)
                return last.value.slerp(first.value, alpha)
            }
            return first.value
        }
        if (time >= last.timeSeconds) {
            if (wraps) {
                val nextTime = first.timeSeconds + durationSeconds
                val span = nextTime - last.timeSeconds
                val alpha = if (span <= 0f) 0f else ((time - last.timeSeconds) / span).coerceIn(0f, 1f)
                return last.value.slerp(first.value, alpha)
            }
            return last.value
        }

        val segment = quatSegmentIndex(keys, time)
        val from = keys[segment]
        val to = keys[segment + 1]
        val span = to.timeSeconds - from.timeSeconds
        val alpha = if (span <= 0f) 0f else ((time - from.timeSeconds) / span).coerceIn(0f, 1f)
        return from.value.slerp(to.value, alpha)
    }

    private fun validateKeysWithinDuration(times: List<Float>, boneIndex: Int, label: String) {
        for (time in times) {
            if (time > durationSeconds) {
                throw AnimationException(
                    "Animation clip '$name' bone $boneIndex $label key at ${time}s " +
                        "is outside duration ${durationSeconds}s",
                )
            }
        }
    }
}

private fun validateKeyTime(timeSeconds: Float, kind: String) {
    if (!timeSeconds.isFinite() || timeSeconds < 0f) {
        throw AnimationException(
            "$kind key time must be finite and >= 0, got $timeSeconds",
        )
    }
}

private fun validateSorted(times: List<Float>, boneIndex: Int, label: String) {
    var previous = Float.NEGATIVE_INFINITY
    for ((index, time) in times.withIndex()) {
        if (time <= previous) {
            throw AnimationException(
                "Bone channel $boneIndex $label key times must be strictly increasing; " +
                    "index $index has $time after $previous",
            )
        }
        previous = time
    }
}

private fun vectorSegmentIndex(keys: List<VectorKey>, time: Float): Int {
    var low = 0
    var high = keys.size - 1
    while (low < high) {
        val middle = (low + high + 1) ushr 1
        if (keys[middle].timeSeconds <= time) low = middle else high = middle - 1
    }
    return low.coerceAtMost(keys.size - 2)
}

private fun quatSegmentIndex(keys: List<QuatKey>, time: Float): Int {
    var low = 0
    var high = keys.size - 1
    while (low < high) {
        val middle = (low + high + 1) ushr 1
        if (keys[middle].timeSeconds <= time) low = middle else high = middle - 1
    }
    return low.coerceAtMost(keys.size - 2)
}
