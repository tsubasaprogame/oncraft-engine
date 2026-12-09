package org.oncraft.animation

/**
 * Blends two clips at explicit sample times. Weights are clamped to `0..1` and normalised, so
 * `(0.2, 0.6)` behaves like `(0.25, 0.75)`. When both clamped weights are zero the skeleton bind
 * pose is returned. Missing bone channels fall back to each bone's bind pose through clip sampling.
 */
object AnimationBlender {

    fun blend(
        skeleton: Skeleton,
        first: AnimationClip,
        firstTimeSeconds: Float,
        second: AnimationClip,
        secondTimeSeconds: Float,
        firstWeight: Float,
        secondWeight: Float,
        firstMode: SamplingMode = SamplingMode.LOOP,
        secondMode: SamplingMode = SamplingMode.LOOP,
    ): Pose {
        val weights = normalizeWeights(firstWeight, secondWeight)
        if (weights.first == 0f && weights.second == 0f) {
            return skeleton.bindPose()
        }
        return skeleton.composePose(
            blendLocalWithWeights(
                skeleton = skeleton,
                first = first,
                firstTimeSeconds = firstTimeSeconds,
                second = second,
                secondTimeSeconds = secondTimeSeconds,
                weights = weights,
                firstMode = firstMode,
                secondMode = secondMode,
            ),
        )
    }

    /**
     * Blends two clips in local space at explicit sample times, using the same clamped and
     * normalised weights as [blend]. `(0, 0)` returns the local bind pose.
     */
    fun blendLocal(
        skeleton: Skeleton,
        first: AnimationClip,
        firstTimeSeconds: Float,
        second: AnimationClip,
        secondTimeSeconds: Float,
        firstWeight: Float,
        secondWeight: Float,
        firstMode: SamplingMode = SamplingMode.LOOP,
        secondMode: SamplingMode = SamplingMode.LOOP,
    ): List<Transform> {
        val weights = normalizeWeights(firstWeight, secondWeight)
        if (weights.first == 0f && weights.second == 0f) {
            return skeleton.localBindPose()
        }
        return blendLocalWithWeights(
            skeleton = skeleton,
            first = first,
            firstTimeSeconds = firstTimeSeconds,
            second = second,
            secondTimeSeconds = secondTimeSeconds,
            weights = weights,
            firstMode = firstMode,
            secondMode = secondMode,
        )
    }

    private fun blendLocalWithWeights(
        skeleton: Skeleton,
        first: AnimationClip,
        firstTimeSeconds: Float,
        second: AnimationClip,
        secondTimeSeconds: Float,
        weights: BlendWeights,
        firstMode: SamplingMode,
        secondMode: SamplingMode,
    ): List<Transform> {
        val firstLocal = first.sampleLocal(skeleton, firstTimeSeconds, firstMode)
        val secondLocal = second.sampleLocal(skeleton, secondTimeSeconds, secondMode)
        val blendedLocal = ArrayList<Transform>(firstLocal.size)
        for (index in firstLocal.indices) {
            blendedLocal.add(
                blendTransform(firstLocal[index], secondLocal[index], weights.first, weights.second),
            )
        }
        return blendedLocal
    }

    private fun blendTransform(
        first: Transform,
        second: Transform,
        firstWeight: Float,
        secondWeight: Float,
    ): Transform {
        // Keep exact endpoint values instead of paying for interpolation round-off.
        if (secondWeight == 0f) return first
        if (firstWeight == 0f) return second
        return Transform(
            translation = first.translation.lerp(second.translation, secondWeight),
            rotation = first.rotation.slerp(second.rotation, secondWeight),
            scale = first.scale.lerp(second.scale, secondWeight),
        )
    }

    private fun normalizeWeights(first: Float, second: Float): BlendWeights {
        if (first.isNaN() || second.isNaN()) {
            throw AnimationException(
                "Animation blend weights must not be NaN, got ($first, $second)",
            )
        }
        if (!first.isFinite() || !second.isFinite()) {
            throw AnimationException(
                "Animation blend weights must be finite, got ($first, $second)",
            )
        }
        val clampedFirst = first.coerceIn(0f, 1f)
        val clampedSecond = second.coerceIn(0f, 1f)
        val total = clampedFirst + clampedSecond
        if (total <= 0f) {
            return BlendWeights(0f, 0f)
        }
        return BlendWeights(clampedFirst / total, clampedSecond / total)
    }

    private data class BlendWeights(val first: Float, val second: Float)
}
